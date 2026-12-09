//! Async wrapper around the VPN interface file descriptor handed over by Android.
//!
//! Each `read` returns exactly one IP packet and each `write` sends exactly one packet,
//! which is the framing `ipstack` expects.

use std::io;
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd, RawFd};
use std::pin::Pin;
use std::sync::Arc;
use std::task::{Context, Poll, ready};

use tokio::io::unix::AsyncFd;
use tokio::io::{AsyncRead, AsyncWrite, ReadBuf};
use tokio::sync::Notify;

pub struct TunDevice {
    fd: AsyncFd<OwnedFd>,
    dead: Arc<Notify>,
    closed: bool,
}

impl TunDevice {
    /// Takes ownership of `raw`. The returned [`Notify`] fires once if the interface goes away,
    /// so the caller can stop the engine instead of spinning on a dead descriptor.
    pub fn new(raw: RawFd) -> io::Result<(Self, Arc<Notify>)> {
        let owned = unsafe { OwnedFd::from_raw_fd(raw) };
        let flags = unsafe { libc::fcntl(raw, libc::F_GETFL) };
        if flags < 0 || unsafe { libc::fcntl(raw, libc::F_SETFL, flags | libc::O_NONBLOCK) } < 0 {
            return Err(io::Error::last_os_error());
        }
        // SAFETY: `owned` is the sole owner of the descriptor and nothing else closes or replaces it
        // while the `AsyncFd` holds it.
        let fd = unsafe { AsyncFd::register(owned) }.map_err(io::Error::from)?;
        let dead = Arc::new(Notify::new());
        Ok((Self { fd, dead: dead.clone(), closed: false }, dead))
    }

    /// Marks the device dead and parks the caller forever; the engine is torn down via `dead`.
    fn mark_dead<T>(&mut self, reason: io::Error) -> Poll<io::Result<T>> {
        if !self.closed {
            self.closed = true;
            log::warn!("VPN interface error: {reason}");
            self.dead.notify_one();
        }
        Poll::Pending
    }
}

fn syscall_result(n: isize) -> io::Result<usize> {
    if n < 0 { Err(io::Error::last_os_error()) } else { Ok(n as usize) }
}

impl AsyncRead for TunDevice {
    fn poll_read(self: Pin<&mut Self>, cx: &mut Context<'_>, buf: &mut ReadBuf<'_>) -> Poll<io::Result<()>> {
        let this = self.get_mut();
        if this.closed {
            return Poll::Pending;
        }
        loop {
            let mut guard = ready!(this.fd.poll_read_ready(cx))?;
            let unfilled = buf.initialize_unfilled();
            let result = guard.try_io(|inner| {
                syscall_result(unsafe { libc::read(inner.as_raw_fd(), unfilled.as_mut_ptr().cast(), unfilled.len()) })
            });
            match result {
                Ok(Ok(0)) => return this.mark_dead(io::ErrorKind::UnexpectedEof.into()),
                Ok(Ok(n)) => {
                    buf.advance(n);
                    return Poll::Ready(Ok(()));
                }
                Ok(Err(e)) if e.kind() == io::ErrorKind::Interrupted => continue,
                Ok(Err(e)) => return this.mark_dead(e),
                Err(_would_block) => continue,
            }
        }
    }
}

impl AsyncWrite for TunDevice {
    fn poll_write(self: Pin<&mut Self>, cx: &mut Context<'_>, buf: &[u8]) -> Poll<io::Result<usize>> {
        let this = self.get_mut();
        if this.closed {
            return Poll::Pending;
        }
        loop {
            let mut guard = ready!(this.fd.poll_write_ready(cx))?;
            let result = guard.try_io(|inner| {
                syscall_result(unsafe { libc::write(inner.as_raw_fd(), buf.as_ptr().cast(), buf.len()) })
            });
            match result {
                Ok(Ok(n)) => return Poll::Ready(Ok(n)),
                Ok(Err(e)) if e.kind() == io::ErrorKind::Interrupted => continue,
                Ok(Err(e)) => return this.mark_dead(e),
                Err(_would_block) => continue,
            }
        }
    }

    fn poll_flush(self: Pin<&mut Self>, _cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        Poll::Ready(Ok(()))
    }

    fn poll_shutdown(self: Pin<&mut Self>, _cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        Poll::Ready(Ok(()))
    }
}
