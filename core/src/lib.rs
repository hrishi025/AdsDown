//! Native packet engine for AdsDown.
//!
//! The Android app hands over the VPN interface descriptor; this crate runs a user-space
//! TCP/IP stack on it, filters DNS and connections, and relays allowed traffic through the
//! device's real network.

pub mod cert;
pub mod config;
pub mod dns;
pub mod engine;
pub mod filter;
pub mod icmp;
pub mod proxy;
pub mod rules;
pub mod sniff;
pub mod stats;
#[cfg(unix)]
mod tun;
pub mod upstream;

#[cfg(target_os = "android")]
mod android {
    use std::collections::HashSet;
    use std::net::{IpAddr, SocketAddr};
    use std::panic::{AssertUnwindSafe, catch_unwind};
    use std::sync::{Arc, Once, OnceLock};
    use std::thread::JoinHandle;
    use std::time::{Duration, Instant};

    use jni::objects::{GlobalRef, JClass, JIntArray, JObject, JObjectArray, JString, JValue};
    use jni::sys::{jboolean, jint, jlong, jstring};
    use jni::{JNIEnv, JavaVM};
    use tokio::sync::oneshot;

    use crate::engine::{self, AppRules, EngineConfig, Shared, UidLookup};
    use crate::filter;
    use crate::tun::TunDevice;
    use crate::upstream::Resolver;

    struct Core {
        shutdown: Option<oneshot::Sender<()>>,
        thread: Option<JoinHandle<()>>,
        shared: Arc<Shared>,
        runtime: Arc<tokio::runtime::Runtime>,
    }

    /// The JVM and a global reference to `NativeCore`, needed to call back into Kotlin from engine threads.
    static JVM: OnceLock<(JavaVM, GlobalRef)> = OnceLock::new();

    fn init_logging() {
        static ONCE: Once = Once::new();
        ONCE.call_once(|| {
            android_logger::init_once(
                android_logger::Config::default()
                    .with_tag("adblockcore")
                    .with_max_level(log::LevelFilter::Info),
            );
        });
    }

    fn strings(env: &mut JNIEnv, array: &JObjectArray) -> jni::errors::Result<Vec<String>> {
        (0..env.get_array_length(array)?)
            .map(|i| {
                let item = JString::from(env.get_object_array_element(array, i)?);
                Ok(env.get_string(&item)?.into())
            })
            .collect()
    }

    fn ints(env: &mut JNIEnv, array: &JIntArray) -> HashSet<i32> {
        let len = env.get_array_length(array).unwrap_or(0).max(0) as usize;
        let mut buf = vec![0; len];
        if env.get_int_array_region(array, 0, &mut buf).is_err() {
            return HashSet::new();
        }
        buf.into_iter().collect()
    }

    fn new_string(env: &mut JNIEnv, s: String) -> jstring {
        env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    }

    fn ip_bytes(ip: IpAddr) -> Vec<u8> {
        match ip {
            IpAddr::V4(v4) => v4.octets().to_vec(),
            IpAddr::V6(v6) => v6.octets().to_vec(),
        }
    }

    /// Calls `NativeCore.ownerUid` (ConnectivityManager.getConnectionOwnerUid) from an engine thread.
    fn owner_uid(proto: i32, local: SocketAddr, remote: SocketAddr) -> i32 {
        let Some((vm, class)) = JVM.get() else { return -1 };
        let Ok(mut env) = vm.attach_current_thread_permanently() else { return -1 };
        let result = env.with_local_frame(8, |env| -> jni::errors::Result<i32> {
            let local_ip = env.byte_array_from_slice(&ip_bytes(local.ip()))?;
            let remote_ip = env.byte_array_from_slice(&ip_bytes(remote.ip()))?;
            env.call_static_method(
                <&JClass>::from(class.as_obj()),
                "ownerUid",
                "(I[BI[BI)I",
                &[
                    JValue::Int(proto),
                    JValue::Object(&local_ip),
                    JValue::Int(local.port() as i32),
                    JValue::Object(&remote_ip),
                    JValue::Int(remote.port() as i32),
                ],
            )?
            .i()
        });
        result.unwrap_or_else(|_| {
            let _ = env.exception_clear();
            -1
        })
    }

    fn start(env: &mut JNIEnv, this: &JObject, fd: i32, config_json: &JString) -> jlong {
        init_logging();
        let config: Option<EngineConfig> = env
            .get_string(config_json)
            .ok()
            .and_then(|s| serde_json::from_str(&String::from(s)).map_err(|e| log::error!("invalid config: {e}")).ok());
        let Some(config) = config else {
            unsafe { libc::close(fd) };
            return 0;
        };
        if JVM.get().is_none() {
            // `this` is the Kotlin `object NativeCore` instance; the callback needs its class.
            let class = env.get_object_class(this).and_then(|c| env.new_global_ref(c));
            match (env.get_java_vm(), class) {
                (Ok(vm), Ok(class)) => {
                    let _ = JVM.set((vm, class));
                }
                _ => log::warn!("per-app attribution unavailable"),
            }
        }
        log::info!("starting engine: {config:?}");
        let lookup: UidLookup = Arc::new(owner_uid);
        let shared = Arc::new(Shared::new(config, Some(lookup)));

        // Create a separate runtime for the proxy
        let proxy_runtime = Arc::new(tokio::runtime::Builder::new_multi_thread()
            .worker_threads(1)
            .thread_name("proxy-worker")
            .enable_all()
            .build()
            .unwrap());

        let (shutdown_tx, shutdown_rx) = oneshot::channel::<()>();
        let engine_shared = shared.clone();
        let spawned = std::thread::Builder::new().name("adblock-core".into()).spawn(move || {
            let runtime = match tokio::runtime::Builder::new_multi_thread()
                .worker_threads(2)
                .thread_name("adblock-worker")
                .enable_all()
                .build()
            {
                Ok(rt) => rt,
                Err(e) => {
                    log::error!("failed to build runtime: {e}");
                    unsafe { libc::close(fd) };
                    return;
                }
            };
            runtime.block_on(async move {
                let (device, dead) = match TunDevice::new(fd) {
                    Ok(device) => device,
                    Err(e) => return log::error!("failed to open VPN interface: {e}"),
                };
                tokio::select! {
                    result = engine::run(device, engine_shared) => if let Err(e) = result {
                        log::error!("engine stopped: {e}");
                    },
                    _ = dead.notified() => log::warn!("VPN interface closed"),
                    _ = shutdown_rx => log::info!("engine stop requested"),
                }
            });
            runtime.shutdown_timeout(Duration::from_secs(1));
            log::info!("engine stopped");
        });
        match spawned {
            Ok(thread) => Box::into_raw(Box::new(Core { shutdown: Some(shutdown_tx), thread: Some(thread), shared, runtime: proxy_runtime })) as jlong,
            Err(e) => {
                log::error!("failed to spawn engine thread: {e}");
                0
            }
        }
    }

    /// # Safety
    /// `handle` must come from `start` and not have been passed to `stop`; the Kotlin side serializes this.
    unsafe fn core<'a>(handle: jlong) -> Option<&'a Core> {
        unsafe { (handle as *const Core).as_ref() }
    }

    fn load_filters(env: &mut JNIEnv, handle: jlong, names: &JObjectArray, paths: &JObjectArray) -> jstring {
        let Some(core) = (unsafe { core(handle) }) else { return std::ptr::null_mut() };
        let (Ok(names), Ok(paths)) = (strings(env, names), strings(env, paths)) else { return std::ptr::null_mut() };
        let started = Instant::now();
        let lists: Vec<(String, String)> = names.into_iter().zip(paths).collect();
        let (set, counts) = filter::load_files(&lists);
        let rules = set.rule_count();
        core.shared.set_filter(set);
        log::info!("loaded {rules} rules from {} lists in {:?}", lists.len(), started.elapsed());
        let counts: serde_json::Map<String, serde_json::Value> = counts.into_iter().map(|(n, c)| (n, c.into())).collect();
        new_string(env, serde_json::json!({ "rules": rules, "lists": counts }).to_string())
    }

    fn load_network(env: &mut JNIEnv, handle: jlong, names: &JObjectArray, paths: &JObjectArray) -> jstring {
        let Some(core) = (unsafe { core(handle) }) else { return std::ptr::null_mut() };
        let (Ok(names), Ok(paths)) = (strings(env, names), strings(env, paths)) else { return std::ptr::null_mut() };
        let started = Instant::now();
        let lists: Vec<(String, String)> = names.into_iter().zip(paths).collect();
        let mut parser = crate::rules::parse::FilterBuilder::default();
        let mut counts = serde_json::Map::new();
        for (name, path) in &lists {
            let text = std::fs::read_to_string(path).unwrap_or_default();
            counts.insert(name.clone(), parser.add_list(name, &text).into());
        }
        let total: u64 = counts.values().filter_map(|v| v.as_u64()).sum();
        let rules = parser.build();
        let network = crate::rules::NetworkSet::new(rules);
        core.shared.set_network(network);
        log::info!("loaded {total} network rules from {} lists in {:?}", lists.len(), started.elapsed());
        new_string(env, serde_json::json!({ "rules": total, "lists": counts }).to_string())
    }

    fn generate_ca(env: &mut JNIEnv) -> jstring {
        match crate::cert::generate_ca() {
            Ok(ca) => new_string(env, serde_json::json!({ "cert": ca.cert_pem, "key": ca.key_pkcs8_b64 }).to_string()),
            Err(e) => {
                log::error!("CA generation failed: {e}");
                std::ptr::null_mut()
            }
        }
    }

    fn start_proxy(env: &mut JNIEnv, handle: jlong, ca_key_b64: JString, ca_cert_pem: JString, safe_browsing: jboolean) -> jboolean {
        use base64::Engine;
        let Some(core) = (unsafe { core(handle) }) else { return 0 };
        let Ok(key_b64) = env.get_string(&ca_key_b64) else { return 0 };
        let Ok(cert_pem) = env.get_string(&ca_cert_pem) else { return 0 };
        let key: String = key_b64.into();
        let cert: String = cert_pem.into();
        let key_bytes = base64::engine::general_purpose::STANDARD.decode(key).unwrap_or_default();
        let cert_bytes = cert.into_bytes();
        let proxy = Arc::new(crate::proxy::Proxy::new(key_bytes, cert_bytes));
        proxy.set_safe_browsing(safe_browsing != 0);
        proxy.start();
        core.shared.set_proxy(Some(proxy.clone()));
        // Start the proxy in the tokio runtime
        let runtime = core.runtime.clone();
        let proxy_clone = proxy.clone();
        let _ = runtime.spawn(async move {
            if let Err(e) = proxy_clone.run("127.0.0.1:8080").await {
                log::error!("proxy error: {e}");
            }
        });
        1
    }

    fn set_app_rules(env: &mut JNIEnv, handle: jlong, wifi: &JIntArray, mobile: &JIntArray, bypass: &JIntArray, allow_quic: &JIntArray, on_mobile: bool) {
        let Some(core) = (unsafe { core(handle) }) else { return };
        let rules = AppRules { block_wifi: ints(env, wifi), block_mobile: ints(env, mobile), bypass: ints(env, bypass), allow_quic: ints(env, allow_quic), on_mobile };
        log::info!("app rules: {} blocked on Wi-Fi, {} on mobile, {} unfiltered, {} QUIC allowed, on mobile: {on_mobile}", rules.block_wifi.len(), rules.block_mobile.len(), rules.bypass.len(), rules.allow_quic.len());
        core.shared.set_apps(rules);
    }

    fn stats(env: &mut JNIEnv, handle: jlong, since: jlong) -> jstring {
        let Some(core) = (unsafe { core(handle) }) else { return std::ptr::null_mut() };
        let json = core.shared.stats.to_json(since.max(0) as u64, core.shared.filter().rule_count());
        new_string(env, json)
    }

    /// Blocking: resolves example.com through `spec` and returns the latency in ms, or -1.
    fn probe(env: &mut JNIEnv, spec: &JString, bootstrap: &JObjectArray) -> jlong {
        init_logging();
        let Ok(spec) = env.get_string(spec).map(String::from) else { return -1 };
        let bootstrap = strings(env, bootstrap).unwrap_or_default();
        let Ok(runtime) = tokio::runtime::Builder::new_current_thread().enable_all().build() else { return -1 };
        let resolver = Resolver::new(&[spec.clone()], &bootstrap);
        if resolver.is_empty() {
            return -1;
        }
        match runtime.block_on(resolver.probe()) {
            Ok(latency) => latency.as_millis() as jlong,
            Err(e) => {
                log::info!("probe {spec} failed: {e}");
                -1
            }
        }
    }

    fn stop(handle: jlong) {
        if handle == 0 {
            return;
        }
        let mut core = unsafe { Box::from_raw(handle as *mut Core) };
        if let Some(tx) = core.shutdown.take() {
            let _ = tx.send(());
        }
        if let Some(thread) = core.thread.take() {
            let _ = thread.join();
        }
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_com_adblockvpn_app_core_NativeCore_start<'local>(
        mut env: JNIEnv<'local>,
        this: JObject<'local>,
        fd: jint,
        config: JString<'local>,
    ) -> jlong {
        catch_unwind(AssertUnwindSafe(|| start(&mut env, &this, fd, &config))).unwrap_or(0)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_com_adblockvpn_app_core_NativeCore_loadFilters<'local>(
        mut env: JNIEnv<'local>,
        _this: JObject<'local>,
        handle: jlong,
        names: JObjectArray<'local>,
        paths: JObjectArray<'local>,
    ) -> jstring {
        catch_unwind(AssertUnwindSafe(|| load_filters(&mut env, handle, &names, &paths))).unwrap_or(std::ptr::null_mut())
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_com_adblockvpn_app_core_NativeCore_loadNetwork<'local>(
        mut env: JNIEnv<'local>,
        _this: JObject<'local>,
        handle: jlong,
        names: JObjectArray<'local>,
        paths: JObjectArray<'local>,
    ) -> jstring {
        catch_unwind(AssertUnwindSafe(|| load_network(&mut env, handle, &names, &paths))).unwrap_or(std::ptr::null_mut())
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_com_adblockvpn_app_core_NativeCore_generateCa<'local>(
        mut env: JNIEnv<'local>,
        _this: JObject<'local>,
    ) -> jstring {
        catch_unwind(AssertUnwindSafe(|| generate_ca(&mut env))).unwrap_or(std::ptr::null_mut())
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_com_adblockvpn_app_core_NativeCore_startProxy<'local>(
        mut env: JNIEnv<'local>,
        _this: JObject<'local>,
        handle: jlong,
        ca_key_b64: JString<'local>,
        ca_cert_pem: JString<'local>,
        safe_browsing: jboolean,
    ) -> jboolean {
        catch_unwind(AssertUnwindSafe(|| start_proxy(&mut env, handle, ca_key_b64, ca_cert_pem, safe_browsing))).unwrap_or(0)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_com_adblockvpn_app_core_NativeCore_setAppRules<'local>(
        mut env: JNIEnv<'local>,
        _this: JObject<'local>,
        handle: jlong,
        block_wifi: JIntArray<'local>,
        block_mobile: JIntArray<'local>,
        bypass: JIntArray<'local>,
        allow_quic: JIntArray<'local>,
        on_mobile: jboolean,
    ) {
        let _ = catch_unwind(AssertUnwindSafe(|| set_app_rules(&mut env, handle, &block_wifi, &block_mobile, &bypass, &allow_quic, on_mobile != 0)));
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_com_adblockvpn_app_core_NativeCore_stats<'local>(
        mut env: JNIEnv<'local>,
        _this: JObject<'local>,
        handle: jlong,
        since: jlong,
    ) -> jstring {
        catch_unwind(AssertUnwindSafe(|| stats(&mut env, handle, since))).unwrap_or(std::ptr::null_mut())
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_com_adblockvpn_app_core_NativeCore_probeUpstream<'local>(
        mut env: JNIEnv<'local>,
        _this: JObject<'local>,
        spec: JString<'local>,
        bootstrap: JObjectArray<'local>,
    ) -> jlong {
        catch_unwind(AssertUnwindSafe(|| probe(&mut env, &spec, &bootstrap))).unwrap_or(-1)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_com_adblockvpn_app_core_NativeCore_stop<'local>(_env: JNIEnv<'local>, _this: JObject<'local>, handle: jlong) {
        let _ = catch_unwind(|| stop(handle));
    }
}
