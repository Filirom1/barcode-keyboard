use anyhow::{Context, Result, anyhow, bail};
use iroh::EndpointId;
use jni::{
    EnvUnowned,
    errors::ThrowRuntimeExAndDefault,
    objects::{JClass, JString},
    sys::{jboolean, jlong, jstring},
};
use n0_future::StreamExt;
use std::{
    any::Any,
    panic::{AssertUnwindSafe, catch_unwind},
    time::Duration,
};
use tokio::runtime::{Builder, Runtime};

const STARTUP_TIMEOUT: Duration = Duration::from_secs(15);
const SEND_TIMEOUT: Duration = Duration::from_secs(15);
const SHUTDOWN_TIMEOUT: Duration = Duration::from_secs(3);

#[cfg(all(target_os = "android", feature = "android-debug-logs"))]
mod android_tracing {
    use std::{
        ffi::CString,
        io::{self, Write},
        os::raw::{c_char, c_int},
    };
    use tracing_subscriber::fmt::writer::MakeWriter;

    const ANDROID_LOG_DEBUG: c_int = 3;
    static TAG: &[u8] = b"BarcodeKeyboard\0";

    #[link(name = "log")]
    unsafe extern "C" {
        fn __android_log_write(priority: c_int, tag: *const c_char, text: *const c_char) -> c_int;
    }

    pub struct AndroidLogMakeWriter;
    pub struct AndroidLogWriter(Vec<u8>);

    impl<'a> MakeWriter<'a> for AndroidLogMakeWriter {
        type Writer = AndroidLogWriter;

        fn make_writer(&'a self) -> Self::Writer {
            AndroidLogWriter(Vec::new())
        }
    }

    impl Write for AndroidLogWriter {
        fn write(&mut self, bytes: &[u8]) -> io::Result<usize> {
            self.0.extend_from_slice(bytes);
            Ok(bytes.len())
        }

        fn flush(&mut self) -> io::Result<()> {
            Ok(())
        }
    }

    impl Drop for AndroidLogWriter {
        fn drop(&mut self) {
            let message = String::from_utf8_lossy(&self.0).replace('\0', "�");
            let Ok(message) = CString::new(message) else {
                return;
            };
            unsafe {
                __android_log_write(ANDROID_LOG_DEBUG, TAG.as_ptr().cast(), message.as_ptr());
            }
        }
    }

    pub fn init() {
        let _ = tracing_subscriber::fmt()
            .with_writer(AndroidLogMakeWriter)
            .with_ansi(false)
            .with_max_level(tracing::Level::DEBUG)
            .try_init();
    }
}

use crate::node::{ConnectEvent, EchoNode};

/// Android-owned native node. Keep the Tokio runtime alive for as long as the
/// Iroh endpoint and its spawned protocol tasks are alive.
struct NativeNode {
    // Drop the router before shutting down its runtime.
    node: EchoNode,
    runtime: Runtime,
}

impl NativeNode {
    fn new() -> Result<Self> {
        #[cfg(all(target_os = "android", feature = "android-debug-logs"))]
        android_tracing::init();

        let runtime = Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()?;
        match runtime
            .block_on(async { tokio::time::timeout(STARTUP_TIMEOUT, EchoNode::spawn()).await })
        {
            Ok(Ok(node)) => Ok(Self { node, runtime }),
            Ok(Err(error)) => {
                runtime.shutdown_timeout(Duration::from_secs(2));
                Err(error.into())
            }
            Err(_) => {
                runtime.shutdown_timeout(Duration::from_secs(2));
                Err(anyhow!("timed out while starting Iroh endpoint"))
            }
        }
    }

    fn connect(&self, endpoint: &str, payload: String) -> Result<String> {
        let endpoint_id = endpoint.parse().context("invalid Iroh endpoint ID")?;
        self.runtime
            .block_on(async {
                tokio::time::timeout(SEND_TIMEOUT, async {
                    let mut events = self.node.connect(endpoint_id, payload);
                    let mut path = "unknown".to_string();
                    while let Some(event) = events.next().await {
                        match event {
                            ConnectEvent::Sent { path: selected, .. } => {
                                path = selected.to_string()
                            }
                            ConnectEvent::Closed { error } => {
                                if let Some(error) = error {
                                    bail!(error);
                                }
                                return Ok(path);
                            }
                            _ => {}
                        }
                    }
                    bail!("Iroh connection ended without a close event")
                })
                .await
            })
            .context("timeout while sending barcode")?
    }

    fn close(self) -> Result<()> {
        let Self { node, runtime } = self;
        let shutdown_result = match runtime
            .block_on(async { tokio::time::timeout(SHUTDOWN_TIMEOUT, node.shutdown()).await })
        {
            Ok(Ok(())) => Ok(()),
            Ok(Err(error)) => Err(error).context("failed to shut down Iroh router"),
            Err(_) => Err(anyhow!("timed out while shutting down Iroh router")),
        };
        drop(node);
        runtime.shutdown_timeout(Duration::from_secs(2));
        shutdown_result
    }
}

fn panic_message(payload: &(dyn Any + Send)) -> &str {
    payload
        .downcast_ref::<String>()
        .map(String::as_str)
        .or_else(|| payload.downcast_ref::<&'static str>().copied())
        .unwrap_or("unknown Rust panic")
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_filirom1_barcodekeyboard_NativeIroh_isValidEndpoint<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    endpoint: JString<'local>,
) -> jboolean {
    env.with_env(|env| -> jni::errors::Result<jboolean> {
        let endpoint = endpoint.try_to_string(env)?;
        Ok(endpoint.parse::<EndpointId>().is_ok() as jboolean)
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_filirom1_barcodekeyboard_NativeIroh_createNode<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> jlong {
    env.with_env(|_| -> jni::errors::Result<jlong> {
        let node = match catch_unwind(AssertUnwindSafe(NativeNode::new)) {
            Ok(Ok(node)) => node,
            Ok(Err(error)) => {
                return Err(jni::errors::Error::ParseFailed(format!("{error:#}")));
            }
            Err(payload) => {
                let message = format!("Native Iroh startup panicked: {}", panic_message(&*payload));
                #[cfg(all(target_os = "android", feature = "android-debug-logs"))]
                tracing::error!("{message}");
                return Err(jni::errors::Error::ParseFailed(message));
            }
        };
        Ok(Box::into_raw(Box::new(node)) as jlong)
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_filirom1_barcodekeyboard_NativeIroh_connect<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: jlong,
    endpoint: JString<'local>,
    payload: JString<'local>,
) -> jstring {
    env.with_env(|env| -> jni::errors::Result<jstring> {
        let endpoint = endpoint.try_to_string(env)?;
        let payload = payload.try_to_string(env)?;
        let result = catch_unwind(AssertUnwindSafe(|| -> Result<String> {
            let node = unsafe { (handle as *const NativeNode).as_ref() }
                .ok_or_else(|| anyhow!("Iroh endpoint is not running"))?;
            node.connect(&endpoint, payload)
        }));
        let message = match result {
            Ok(Ok(path)) => format!("ok:{path}"),
            Ok(Err(error)) => format!("error:{error:#}"),
            Err(payload) => format!("error:Native Iroh panicked: {}", panic_message(&*payload)),
        };
        Ok(env.new_string(message)?.into_raw())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_filirom1_barcodekeyboard_NativeIroh_closeNode<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: jlong,
) {
    env.with_env(|_| -> jni::errors::Result<()> {
        if handle != 0 {
            // The handle is allocated by createNode and released exactly once by
            // ScannerActivity when its native endpoint is no longer needed.
            unsafe { Box::from_raw(handle as *mut NativeNode) }
                .close()
                .map_err(|error| jni::errors::Error::ParseFailed(format!("{error:#}")))?;
        }
        Ok(())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}
