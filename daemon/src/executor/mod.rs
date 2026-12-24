pub mod cli;

use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::future::Future;
use std::pin::Pin;
use std::sync::Arc;
use std::sync::atomic::{AtomicUsize, Ordering};
use thiserror::Error;
use tokio::sync::Notify;

pub type BoxFuture<'a, T> = Pin<Box<dyn Future<Output = T> + Send + 'a>>;

pub const DEFAULT_SCREEN_MAX_LONG_EDGE: u32 = 1080;
pub const MIN_SCREEN_LONG_EDGE: u32 = 720;
pub const MAX_SCREEN_LONG_EDGE: u32 = 1080;
pub const DEFAULT_JPEG_QUALITY: u8 = 70;
pub const ROOT_SHELL_INLINE_LIMIT: usize = 16 * 1024;

#[derive(Debug, Error)]
pub enum ExecutorError {
    #[error("unsupported tool `{0}`")]
    UnsupportedTool(String),
    #[error("invalid tool parameters: {0}")]
    InvalidParams(String),
    #[error("execution cancelled")]
    Cancelled,
    #[error("execution timed out after {0} ms")]
    Timeout(u64),
    #[error("execution denied: {0}")]
    Denied(String),
    #[error("execution failed: {0}")]
    Failed(String),
}

// ---------------------------------------------------------------------------
// Tool parameter & output types (strictly separating raw image bytes from JSON control data)
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Deserialize)]
pub struct ScreenCaptureParams {
    #[serde(default = "default_max_long_edge")]
    pub max_long_edge: u32,
    #[serde(default = "default_jpeg_quality")]
    pub jpeg_quality: u8,
    #[serde(default)]
    pub display_id: u32,
}

impl Default for ScreenCaptureParams {
    fn default() -> Self {
        Self {
            max_long_edge: DEFAULT_SCREEN_MAX_LONG_EDGE,
            jpeg_quality: DEFAULT_JPEG_QUALITY,
            display_id: 0,
        }
    }
}

fn default_max_long_edge() -> u32 {
    DEFAULT_SCREEN_MAX_LONG_EDGE
}

fn default_jpeg_quality() -> u8 {
    DEFAULT_JPEG_QUALITY
}

/// Raw image capture output — kept strictly separate from JSON control responses so binary
/// buffers never bloat control channels and Phase 2 `helper.dex` can return raw JPEG/PNG bytes directly.
#[derive(Debug, Clone)]
pub struct ScreenCaptureOutput {
    pub image_bytes: Vec<u8>,
    pub mime_type: String,
    pub orig_width: u32,
    pub orig_height: u32,
    pub scaled_width: u32,
    pub scaled_height: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ScreenCaptureMetadata {
    pub mime_type: String,
    pub byte_len: usize,
    pub orig_width: u32,
    pub orig_height: u32,
    pub scaled_width: u32,
    pub scaled_height: u32,
}

impl ScreenCaptureOutput {
    pub fn metadata(&self) -> ScreenCaptureMetadata {
        ScreenCaptureMetadata {
            mime_type: self.mime_type.clone(),
            byte_len: self.image_bytes.len(),
            orig_width: self.orig_width,
            orig_height: self.orig_height,
            scaled_width: self.scaled_width,
            scaled_height: self.scaled_height,
        }
    }
}

#[derive(Debug, Clone, Deserialize)]
pub struct UiTreeParams {
    #[serde(default = "default_max_nodes")]
    pub max_nodes: usize,
    #[serde(default)]
    pub include_invisible: bool,
}

impl Default for UiTreeParams {
    fn default() -> Self {
        Self {
            max_nodes: 300,
            include_invisible: false,
        }
    }
}

fn default_max_nodes() -> usize {
    300
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct UiNode {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub text: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub content_desc: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub resource_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub class: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub package: Option<String>,
    #[serde(skip_serializing_if = "is_false")]
    pub clickable: bool,
    #[serde(skip_serializing_if = "is_false")]
    pub long_clickable: bool,
    #[serde(skip_serializing_if = "is_false")]
    pub scrollable: bool,
    #[serde(skip_serializing_if = "is_false")]
    pub focused: bool,
    pub bounds: [i32; 4],
    pub center: [i32; 2],
}

fn is_false(b: &bool) -> bool {
    !*b
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct UiTreeOutput {
    pub nodes: Vec<UiNode>,
    pub raw_node_count: usize,
    pub pruned_node_count: usize,
    pub truncated: bool,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(tag = "action", rename_all = "snake_case")]
pub enum InputActionParams {
    Tap {
        x: i32,
        y: i32,
    },
    LongPress {
        x: i32,
        y: i32,
        #[serde(default = "default_long_press_ms")]
        duration_ms: u32,
    },
    Swipe {
        start_x: i32,
        start_y: i32,
        end_x: i32,
        end_y: i32,
        #[serde(default = "default_swipe_ms")]
        duration_ms: u32,
    },
    Keyevent {
        keycode: String,
        #[serde(default)]
        long_press: bool,
    },
}

fn default_long_press_ms() -> u32 {
    600
}

fn default_swipe_ms() -> u32 {
    300
}

/// Normalized coordinate overlay event broadcast over `app_ws` so the Android UI can render
/// touch/swipe previews on the live thumbnail.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct InputOverlayEvent {
    pub action: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub x: Option<i32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub y: Option<i32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub end_x: Option<i32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub end_y: Option<i32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub norm_x: Option<f32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub norm_y: Option<f32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub norm_end_x: Option<f32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub norm_end_y: Option<f32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub display_width: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub display_height: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub keycode: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct InputActionOutput {
    pub ok: bool,
    pub action: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub overlay: Option<InputOverlayEvent>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct InputUnicodeParams {
    pub text: String,
    /// Optional fallback IME ID (e.g., `com.android.adbkeyboard/.AdbIME`) if `cmd clipboard` is unavailable.
    #[serde(default)]
    pub fallback_ime: Option<String>,
    /// Delay in ms between clipboard write and `KEYCODE_PASTE` (279).
    #[serde(default = "default_paste_delay_ms")]
    pub paste_delay_ms: u64,
}

fn default_paste_delay_ms() -> u64 {
    80
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct InputUnicodeOutput {
    pub ok: bool,
    pub method: String,
    pub char_count: usize,
    pub ime_switched: bool,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(tag = "action", rename_all = "snake_case")]
pub enum AppControlParams {
    Launch {
        package_name: String,
        #[serde(default)]
        activity: Option<String>,
    },
    ForceStop {
        package_name: String,
    },
    ListPackages {
        #[serde(default = "default_pkg_filter")]
        filter: String,
        #[serde(default)]
        query: Option<String>,
        #[serde(default = "default_pkg_limit")]
        limit: usize,
    },
    CurrentFocus,
}

fn default_pkg_filter() -> String {
    "third_party".to_string()
}

fn default_pkg_limit() -> usize {
    100
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FocusInfo {
    pub package: Option<String>,
    pub activity: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub raw_line: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppControlOutput {
    pub action: String,
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub package_name: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub focus: Option<FocusInfo>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub packages: Option<Vec<String>>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub total_matched: Option<usize>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct ReadNotificationsParams {
    #[serde(default = "default_max_notifications")]
    pub max_entries: usize,
    #[serde(default)]
    pub package_filter: Option<String>,
    #[serde(default = "default_max_notif_chars")]
    pub max_text_chars: usize,
}

impl Default for ReadNotificationsParams {
    fn default() -> Self {
        Self {
            max_entries: 20,
            package_filter: None,
            max_text_chars: 240,
        }
    }
}

fn default_max_notifications() -> usize {
    20
}

fn default_max_notif_chars() -> usize {
    240
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct NotificationEntry {
    pub package: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub tag: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub title: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub text: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub sub_text: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ReadNotificationsOutput {
    pub notifications: Vec<NotificationEntry>,
    pub total_parsed: usize,
    pub truncated: bool,
}

#[derive(Debug, Clone, Deserialize)]
pub struct RootShellParams {
    pub program: String,
    #[serde(default)]
    pub args: Vec<String>,
    #[serde(default)]
    pub cwd: Option<String>,
    #[serde(default = "default_shell_timeout_ms")]
    pub timeout_ms: u64,
}

fn default_shell_timeout_ms() -> u64 {
    15_000
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RootShellOutput {
    pub exit_code: Option<i32>,
    pub timed_out: bool,
    pub stdout: String,
    pub stderr: String,
    pub stdout_total_bytes: usize,
    pub stderr_total_bytes: usize,
    pub stdout_truncated: bool,
    pub stderr_truncated: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub stdout_spill_path: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub stderr_spill_path: Option<String>,
}

/// Strictly separated structured control response (never embeds raw image byte arrays).
#[derive(Debug, Clone, Serialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum ControlResponse {
    UiTree(UiTreeOutput),
    InputAction(InputActionOutput),
    InputUnicode(InputUnicodeOutput),
    AppControl(AppControlOutput),
    ReadNotifications(ReadNotificationsOutput),
    RootShell(RootShellOutput),
}

/// Top-level executor result separating raw image bytes from JSON control responses.
#[derive(Debug, Clone)]
pub enum ExecutionOutput {
    Image(ScreenCaptureOutput),
    Control(ControlResponse),
}

/// Generic tool call envelope used by MCP router and tests.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ToolCallRequest {
    pub call_id: String,
    pub tool_name: String,
    #[serde(default)]
    pub arguments: Value,
    #[serde(default)]
    pub session_id: Option<String>,
    #[serde(default)]
    pub turn_id: Option<String>,
}

/// Async device execution backend trait.
///
/// Phase 1 uses `CliExecutor` (`screencap`, `uiautomator`, `input`, `cmd`, `am`, `pm`, `dumpsys`).
/// Phase 2 `helper.dex` (`app_process`) implements the same trait and wraps `CliExecutor` via
/// `FallbackExecutor` so any reflection or process error falls back transparently.
pub trait Executor: Send + Sync {
    fn backend_name(&self) -> &'static str;

    fn screen_capture(
        &self,
        params: ScreenCaptureParams,
    ) -> BoxFuture<'_, Result<ScreenCaptureOutput, ExecutorError>>;

    fn ui_tree(&self, params: UiTreeParams) -> BoxFuture<'_, Result<UiTreeOutput, ExecutorError>>;

    fn input_action(
        &self,
        params: InputActionParams,
    ) -> BoxFuture<'_, Result<InputActionOutput, ExecutorError>>;

    fn input_unicode(
        &self,
        params: InputUnicodeParams,
    ) -> BoxFuture<'_, Result<InputUnicodeOutput, ExecutorError>>;

    fn app_control(
        &self,
        params: AppControlParams,
    ) -> BoxFuture<'_, Result<AppControlOutput, ExecutorError>>;

    fn read_notifications(
        &self,
        params: ReadNotificationsParams,
    ) -> BoxFuture<'_, Result<ReadNotificationsOutput, ExecutorError>>;

    fn root_shell(
        &self,
        params: RootShellParams,
    ) -> BoxFuture<'_, Result<RootShellOutput, ExecutorError>>;

    /// Cancel all currently running child processes/tasks (invoked during emergency stop).
    fn cancel_active(&self) -> BoxFuture<'_, usize>;
}

/// Dispatch a generic JSON `ToolCallRequest` onto any `Executor`.
pub async fn dispatch_tool_call(
    executor: &dyn Executor,
    call: &ToolCallRequest,
) -> Result<ExecutionOutput, ExecutorError> {
    let args = if call.arguments.is_null() {
        serde_json::json!({})
    } else {
        call.arguments.clone()
    };

    match call.tool_name.as_str() {
        "screen_capture" => {
            let p: ScreenCaptureParams = serde_json::from_value(args)
                .map_err(|e| ExecutorError::InvalidParams(e.to_string()))?;
            Ok(ExecutionOutput::Image(executor.screen_capture(p).await?))
        }
        "ui_tree" => {
            let p: UiTreeParams = serde_json::from_value(args)
                .map_err(|e| ExecutorError::InvalidParams(e.to_string()))?;
            Ok(ExecutionOutput::Control(ControlResponse::UiTree(
                executor.ui_tree(p).await?,
            )))
        }
        "input_action" => {
            let p: InputActionParams = serde_json::from_value(args)
                .map_err(|e| ExecutorError::InvalidParams(e.to_string()))?;
            Ok(ExecutionOutput::Control(ControlResponse::InputAction(
                executor.input_action(p).await?,
            )))
        }
        "input_unicode" => {
            let p: InputUnicodeParams = serde_json::from_value(args)
                .map_err(|e| ExecutorError::InvalidParams(e.to_string()))?;
            Ok(ExecutionOutput::Control(ControlResponse::InputUnicode(
                executor.input_unicode(p).await?,
            )))
        }
        "app_control" => {
            let p: AppControlParams = serde_json::from_value(args)
                .map_err(|e| ExecutorError::InvalidParams(e.to_string()))?;
            Ok(ExecutionOutput::Control(ControlResponse::AppControl(
                executor.app_control(p).await?,
            )))
        }
        "read_notifications" => {
            let p: ReadNotificationsParams = serde_json::from_value(args)
                .map_err(|e| ExecutorError::InvalidParams(e.to_string()))?;
            Ok(ExecutionOutput::Control(ControlResponse::ReadNotifications(
                executor.read_notifications(p).await?,
            )))
        }
        "root_shell" => {
            let p: RootShellParams = serde_json::from_value(args)
                .map_err(|e| ExecutorError::InvalidParams(e.to_string()))?;
            Ok(ExecutionOutput::Control(ControlResponse::RootShell(
                executor.root_shell(p).await?,
            )))
        }
        other => Err(ExecutorError::UnsupportedTool(other.to_string())),
    }
}

/// Phase 2-ready wrapper: tries `primary` (e.g. `helper.dex`), automatically falling back to
/// `fallback` (`CliExecutor`) on operational failure.
pub struct FallbackExecutor {
    primary: Option<Arc<dyn Executor>>,
    fallback: Arc<dyn Executor>,
}

impl FallbackExecutor {
    pub fn new(primary: Option<Arc<dyn Executor>>, fallback: Arc<dyn Executor>) -> Self {
        Self { primary, fallback }
    }
}

impl Executor for FallbackExecutor {
    fn backend_name(&self) -> &'static str {
        self.primary
            .as_deref()
            .map(Executor::backend_name)
            .unwrap_or_else(|| self.fallback.backend_name())
    }

    fn screen_capture(
        &self,
        params: ScreenCaptureParams,
    ) -> BoxFuture<'_, Result<ScreenCaptureOutput, ExecutorError>> {
        Box::pin(async move {
            if let Some(primary) = &self.primary {
                match primary.screen_capture(params.clone()).await {
                    Ok(ok) => return Ok(ok),
                    Err(err) => {
                        tracing::warn!(error = %err, "primary executor screen_capture failed; falling back to CLI");
                    }
                }
            }
            self.fallback.screen_capture(params).await
        })
    }

    fn ui_tree(&self, params: UiTreeParams) -> BoxFuture<'_, Result<UiTreeOutput, ExecutorError>> {
        Box::pin(async move {
            if let Some(primary) = &self.primary {
                match primary.ui_tree(params.clone()).await {
                    Ok(ok) => return Ok(ok),
                    Err(err) => {
                        tracing::warn!(error = %err, "primary executor ui_tree failed; falling back to CLI");
                    }
                }
            }
            self.fallback.ui_tree(params).await
        })
    }

    fn input_action(
        &self,
        params: InputActionParams,
    ) -> BoxFuture<'_, Result<InputActionOutput, ExecutorError>> {
        Box::pin(async move {
            if let Some(primary) = &self.primary {
                match primary.input_action(params.clone()).await {
                    Ok(ok) => return Ok(ok),
                    Err(err) => {
                        tracing::warn!(error = %err, "primary executor input_action failed; falling back to CLI");
                    }
                }
            }
            self.fallback.input_action(params).await
        })
    }

    fn input_unicode(
        &self,
        params: InputUnicodeParams,
    ) -> BoxFuture<'_, Result<InputUnicodeOutput, ExecutorError>> {
        Box::pin(async move {
            if let Some(primary) = &self.primary {
                match primary.input_unicode(params.clone()).await {
                    Ok(ok) => return Ok(ok),
                    Err(err) => {
                        tracing::warn!(error = %err, "primary executor input_unicode failed; falling back to CLI");
                    }
                }
            }
            self.fallback.input_unicode(params).await
        })
    }

    fn app_control(
        &self,
        params: AppControlParams,
    ) -> BoxFuture<'_, Result<AppControlOutput, ExecutorError>> {
        Box::pin(async move {
            if let Some(primary) = &self.primary {
                match primary.app_control(params.clone()).await {
                    Ok(ok) => return Ok(ok),
                    Err(err) => {
                        tracing::warn!(error = %err, "primary executor app_control failed; falling back to CLI");
                    }
                }
            }
            self.fallback.app_control(params).await
        })
    }

    fn read_notifications(
        &self,
        params: ReadNotificationsParams,
    ) -> BoxFuture<'_, Result<ReadNotificationsOutput, ExecutorError>> {
        Box::pin(async move {
            if let Some(primary) = &self.primary {
                match primary.read_notifications(params.clone()).await {
                    Ok(ok) => return Ok(ok),
                    Err(err) => {
                        tracing::warn!(error = %err, "primary executor read_notifications failed; falling back to CLI");
                    }
                }
            }
            self.fallback.read_notifications(params).await
        })
    }

    fn root_shell(
        &self,
        params: RootShellParams,
    ) -> BoxFuture<'_, Result<RootShellOutput, ExecutorError>> {
        self.fallback.root_shell(params)
    }

    fn cancel_active(&self) -> BoxFuture<'_, usize> {
        Box::pin(async move {
            let mut total = self.fallback.cancel_active().await;
            if let Some(primary) = &self.primary {
                total += primary.cancel_active().await;
            }
            total
        })
    }
}

/// Deterministic in-memory stub executor for host unit/integration tests.
#[derive(Debug, Default)]
pub struct StubExecutor {
    active_count: AtomicUsize,
    cancel_notify: Arc<Notify>,
    simulated_delay_ms: u64,
    foreground_package: Option<String>,
}

impl StubExecutor {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn with_delay_ms(simulated_delay_ms: u64) -> Self {
        Self {
            active_count: AtomicUsize::new(0),
            cancel_notify: Arc::new(Notify::new()),
            simulated_delay_ms,
            foreground_package: None,
        }
    }

    pub fn with_foreground_package(mut self, pkg: impl Into<String>) -> Self {
        self.foreground_package = Some(pkg.into());
        self
    }

    async fn wait_or_cancel(&self) -> Result<(), ExecutorError> {
        if self.simulated_delay_ms > 0 {
            let notified = self.cancel_notify.notified();
            tokio::select! {
                _ = notified => return Err(ExecutorError::Cancelled),
                _ = tokio::time::sleep(std::time::Duration::from_millis(self.simulated_delay_ms)) => {}
            }
        }
        Ok(())
    }
}

impl Executor for StubExecutor {
    fn backend_name(&self) -> &'static str {
        "stub"
    }

    fn screen_capture(
        &self,
        params: ScreenCaptureParams,
    ) -> BoxFuture<'_, Result<ScreenCaptureOutput, ExecutorError>> {
        Box::pin(async move {
            self.active_count.fetch_add(1, Ordering::SeqCst);
            let _guard = ActiveGuard(&self.active_count);
            self.wait_or_cancel().await?;

            let long_edge = params
                .max_long_edge
                .clamp(MIN_SCREEN_LONG_EDGE, MAX_SCREEN_LONG_EDGE);
            Ok(ScreenCaptureOutput {
                image_bytes: vec![0xFF, 0xD8, 0xFF, 0xD9], // minimal JPEG SOI+EOI marker
                mime_type: "image/jpeg".to_string(),
                orig_width: 1440,
                orig_height: 3200,
                scaled_width: (1440 * long_edge) / 3200,
                scaled_height: long_edge,
            })
        })
    }

    fn ui_tree(&self, _params: UiTreeParams) -> BoxFuture<'_, Result<UiTreeOutput, ExecutorError>> {
        Box::pin(async move {
            self.active_count.fetch_add(1, Ordering::SeqCst);
            let _guard = ActiveGuard(&self.active_count);
            self.wait_or_cancel().await?;

            Ok(UiTreeOutput {
                nodes: vec![UiNode {
                    text: Some("OK".to_string()),
                    content_desc: None,
                    resource_id: Some("android:id/button1".to_string()),
                    class: Some("android.widget.Button".to_string()),
                    package: self.foreground_package.clone(),
                    clickable: true,
                    long_clickable: false,
                    scrollable: false,
                    focused: false,
                    bounds: [100, 200, 300, 280],
                    center: [200, 240],
                }],
                raw_node_count: 3,
                pruned_node_count: 1,
                truncated: false,
            })
        })
    }

    fn input_action(
        &self,
        params: InputActionParams,
    ) -> BoxFuture<'_, Result<InputActionOutput, ExecutorError>> {
        Box::pin(async move {
            self.active_count.fetch_add(1, Ordering::SeqCst);
            let _guard = ActiveGuard(&self.active_count);
            self.wait_or_cancel().await?;

            let (action, overlay) = match params {
                InputActionParams::Tap { x, y } => (
                    "tap".to_string(),
                    Some(InputOverlayEvent {
                        action: "tap".to_string(),
                        x: Some(x),
                        y: Some(y),
                        end_x: None,
                        end_y: None,
                        norm_x: Some(x as f32 / 1440.0),
                        norm_y: Some(y as f32 / 3200.0),
                        norm_end_x: None,
                        norm_end_y: None,
                        display_width: Some(1440),
                        display_height: Some(3200),
                        keycode: None,
                    }),
                ),
                InputActionParams::LongPress { x, y, .. } => (
                    "long_press".to_string(),
                    Some(InputOverlayEvent {
                        action: "long_press".to_string(),
                        x: Some(x),
                        y: Some(y),
                        end_x: None,
                        end_y: None,
                        norm_x: Some(x as f32 / 1440.0),
                        norm_y: Some(y as f32 / 3200.0),
                        norm_end_x: None,
                        norm_end_y: None,
                        display_width: Some(1440),
                        display_height: Some(3200),
                        keycode: None,
                    }),
                ),
                InputActionParams::Swipe {
                    start_x,
                    start_y,
                    end_x,
                    end_y,
                    ..
                } => (
                    "swipe".to_string(),
                    Some(InputOverlayEvent {
                        action: "swipe".to_string(),
                        x: Some(start_x),
                        y: Some(start_y),
                        end_x: Some(end_x),
                        end_y: Some(end_y),
                        norm_x: Some(start_x as f32 / 1440.0),
                        norm_y: Some(start_y as f32 / 3200.0),
                        norm_end_x: Some(end_x as f32 / 1440.0),
                        norm_end_y: Some(end_y as f32 / 3200.0),
                        display_width: Some(1440),
                        display_height: Some(3200),
                        keycode: None,
                    }),
                ),
                InputActionParams::Keyevent { keycode, .. } => (
                    "keyevent".to_string(),
                    Some(InputOverlayEvent {
                        action: "keyevent".to_string(),
                        x: None,
                        y: None,
                        end_x: None,
                        end_y: None,
                        norm_x: None,
                        norm_y: None,
                        norm_end_x: None,
                        norm_end_y: None,
                        display_width: None,
                        display_height: None,
                        keycode: Some(keycode),
                    }),
                ),
            };
            Ok(InputActionOutput {
                ok: true,
                action,
                overlay,
            })
        })
    }

    fn input_unicode(
        &self,
        params: InputUnicodeParams,
    ) -> BoxFuture<'_, Result<InputUnicodeOutput, ExecutorError>> {
        Box::pin(async move {
            self.active_count.fetch_add(1, Ordering::SeqCst);
            let _guard = ActiveGuard(&self.active_count);
            self.wait_or_cancel().await?;

            Ok(InputUnicodeOutput {
                ok: true,
                method: "stub_clipboard".to_string(),
                char_count: params.text.chars().count(),
                ime_switched: false,
            })
        })
    }

    fn app_control(
        &self,
        params: AppControlParams,
    ) -> BoxFuture<'_, Result<AppControlOutput, ExecutorError>> {
        Box::pin(async move {
            self.active_count.fetch_add(1, Ordering::SeqCst);
            let _guard = ActiveGuard(&self.active_count);
            self.wait_or_cancel().await?;

            match params {
                AppControlParams::CurrentFocus => Ok(AppControlOutput {
                    action: "current_focus".to_string(),
                    ok: true,
                    package_name: self.foreground_package.clone(),
                    focus: Some(FocusInfo {
                        package: self.foreground_package.clone(),
                        activity: Some(".MainActivity".to_string()),
                        raw_line: None,
                    }),
                    packages: None,
                    total_matched: None,
                }),
                AppControlParams::Launch { package_name, .. } => Ok(AppControlOutput {
                    action: "launch".to_string(),
                    ok: true,
                    package_name: Some(package_name),
                    focus: None,
                    packages: None,
                    total_matched: None,
                }),
                AppControlParams::ForceStop { package_name } => Ok(AppControlOutput {
                    action: "force_stop".to_string(),
                    ok: true,
                    package_name: Some(package_name),
                    focus: None,
                    packages: None,
                    total_matched: None,
                }),
                AppControlParams::ListPackages { .. } => Ok(AppControlOutput {
                    action: "list_packages".to_string(),
                    ok: true,
                    package_name: None,
                    focus: None,
                    packages: Some(vec!["com.android.settings".to_string()]),
                    total_matched: Some(1),
                }),
            }
        })
    }

    fn read_notifications(
        &self,
        _params: ReadNotificationsParams,
    ) -> BoxFuture<'_, Result<ReadNotificationsOutput, ExecutorError>> {
        Box::pin(async move {
            self.active_count.fetch_add(1, Ordering::SeqCst);
            let _guard = ActiveGuard(&self.active_count);
            self.wait_or_cancel().await?;

            Ok(ReadNotificationsOutput {
                notifications: Vec::new(),
                total_parsed: 0,
                truncated: false,
            })
        })
    }

    fn root_shell(
        &self,
        params: RootShellParams,
    ) -> BoxFuture<'_, Result<RootShellOutput, ExecutorError>> {
        Box::pin(async move {
            self.active_count.fetch_add(1, Ordering::SeqCst);
            let _guard = ActiveGuard(&self.active_count);
            self.wait_or_cancel().await?;

            let out = format!("stub executed: {} {:?}", params.program, params.args);
            let len = out.len();
            Ok(RootShellOutput {
                exit_code: Some(0),
                timed_out: false,
                stdout: out,
                stderr: String::new(),
                stdout_total_bytes: len,
                stderr_total_bytes: 0,
                stdout_truncated: false,
                stderr_truncated: false,
                stdout_spill_path: None,
                stderr_spill_path: None,
            })
        })
    }

    fn cancel_active(&self) -> BoxFuture<'_, usize> {
        Box::pin(async move {
            let active = self.active_count.load(Ordering::SeqCst);
            if active > 0 {
                self.cancel_notify.notify_waiters();
            }
            active
        })
    }
}

struct ActiveGuard<'a>(&'a AtomicUsize);

impl Drop for ActiveGuard<'_> {
    fn drop(&mut self) {
        self.0.fetch_sub(1, Ordering::SeqCst);
    }
}
