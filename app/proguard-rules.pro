# Native code looks these up by name over JNI.
-keep class com.adsdown.app.core.NativeCore {
    native <methods>;
    public static int ownerUid(int, byte[], int, byte[], int);
}
