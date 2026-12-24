use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tokio::sync::oneshot;

/// Three-tier fail-closed risk classification.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RiskTier {
    /// Read-only inspection on non-blacklisted context (allowed by default).
    ReadOnlyProbe,
    /// State-mutating UI/app/command interaction (session toggle: Ask by default or Auto).
    InteractiveAction,
    /// Hard-blocked high-risk packages or destructive shell commands (ALWAYS asks human).
    MandatoryBlacklist,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RiskCategory {
    HighRiskPackage,
    DangerousShell,
    PrivilegedAction,
    PolicyDefault,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RiskLevel {
    Medium,
    High,
    Critical,
}

/// Per-session policy toggle for approval handling.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SessionPolicyMode {
    #[default]
    Ask,
    Auto,
    /// Full su/root auto-approval mode: auto-approves all permission requests (including
    /// `root_shell` and high-risk commands), while interactive user questions (`is_question`)
    /// still always prompt the user.
    FullSu,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ApprovalOption {
    pub option_id: String,
    pub label: String,
    #[serde(default)]
    pub kind: Option<String>,
    #[serde(default)]
    pub description: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ApprovalPayload {
    pub approval_id: String,
    pub session_id: Option<String>,
    pub turn_id: Option<String>,
    pub tool_name: String,
    pub risk_category: RiskCategory,
    pub risk_level: RiskLevel,
    pub summary: String,
    pub target_package: Option<String>,
    pub argv: Option<Vec<String>>,
    pub requires_explicit_confirm: bool,
    #[serde(default)]
    pub options: Vec<ApprovalOption>,
    #[serde(default)]
    pub is_question: bool,
    pub created_at_ms: u64,
    pub expires_at_ms: u64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ApprovalResolution {
    pub outcome: ApprovalOutcome,
    pub selected_option_id: Option<String>,
    pub reason: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ApprovalDecision {
    ApproveOnce,
    Deny,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ApprovalOutcome {
    Approved,
    Denied,
    Expired,
    Cancelled,
}

impl ApprovalOutcome {
    /// Fail-Closed invariant: only explicit `Approved` allows execution.
    pub fn is_allowed(&self) -> bool {
        matches!(self, Self::Approved)
    }
}

#[derive(Debug, Clone)]
pub struct ActionDescriptor {
    pub session_id: Option<String>,
    pub turn_id: Option<String>,
    pub tool_name: String,
    pub summary: String,
    pub target_package: Option<String>,
    pub foreground_package: Option<String>,
    pub argv: Option<Vec<String>>,
    pub read_only_hint: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PolicyAssessment {
    pub tier: RiskTier,
    pub category: RiskCategory,
    pub level: RiskLevel,
    pub requires_approval: bool,
    pub requires_explicit_confirm: bool,
    pub matched_reason: Option<String>,
}

/// Built-in high-risk package prefixes/exact names (banking, payments, password managers, root managers).
const HIGH_RISK_PACKAGE_EXACT: &[&str] = &[
    // Root managers
    "com.topjohnwu.magisk",
    "me.weishu.kernelsu",
    "com.rifsxd.ksunext",
    "me.bmax.apatch",
    // Password managers
    "com.x8bit.bitwarden",
    "com.onepassword.android",
    "com.agilebits.onepassword",
    "com.lastpass.lpandroid",
    "com.dashlane",
    "proton.android.pass",
    "keepass2android.keepass2android",
    "com.kunzisoft.keepass.free",
    "com.kunzisoft.keepass.libre",
    // Banking & payment apps
    "com.eg.android.AlipayGphone",
    "com.unionpay",
    "com.icbc",
    "com.chinamworld.main",
    "com.android.bankabc",
    "cmb.pb",
    "com.bankcomm.Bankcomm",
    "com.chinamworld.bocmbci",
    "com.paypal.android.p2pmobile",
    "com.google.android.apps.walletnfcrel",
    "com.chase.sig.android",
    "com.infonow.bofa",
];

const HIGH_RISK_PACKAGE_SEGMENTS: &[&str] = &[
    "magisk",
    "kernelsu",
    "ksunext",
    "apatch",
    "bitwarden",
    "onepassword",
    "keepass",
    "lastpass",
    "dashlane",
    "alipay",
    "unionpay",
    "paypal",
    "bank",
    "banking",
    "wallet",
];

/// Evaluates whether a package name belongs to the mandatory high-risk blacklist.
pub fn is_high_risk_package(pkg: &str) -> bool {
    let trimmed = pkg.trim();
    if trimmed.is_empty() {
        return false;
    }
    if HIGH_RISK_PACKAGE_EXACT
        .iter()
        .any(|exact| exact.eq_ignore_ascii_case(trimmed))
    {
        return true;
    }
    let lower = trimmed.to_ascii_lowercase();
    lower.split('.').any(|seg| {
        HIGH_RISK_PACKAGE_SEGMENTS
            .iter()
            .any(|needle| seg == *needle || seg.contains("bank") || seg.contains("keepass"))
    })
}

/// Evaluates whether a structured argv command matches a mandatory dangerous-command pattern.
///
/// Never executes any shell; purely inspects `program` + `args` (and recursively checks `-c`
/// payload tokens if a shell binary is invoked) in a fail-closed manner.
pub fn match_dangerous_argv(argv: &[String]) -> Option<&'static str> {
    let first = argv.first()?.trim();
    if first.is_empty() {
        return Some("empty executable name");
    }
    let prog = first
        .rsplit('/')
        .next()
        .unwrap_or(first)
        .to_ascii_lowercase();
    let args = &argv[1..];

    // Direct destructive binaries
    if prog == "reboot" || prog == "poweroff" || prog == "shutdown" || prog == "halt" {
        return Some("device reboot/poweroff command");
    }
    if prog == "mkfs"
        || prog.starts_with("mkfs.")
        || matches!(
            prog.as_str(),
            "mke2fs"
                | "fdisk"
                | "parted"
                | "sgdisk"
                | "wipefs"
                | "blkdiscard"
                | "flash_image"
                | "fastboot"
        )
    {
        return Some("filesystem format or partition write command");
    }

    // `rm -rf /` or destructive recursive removal of system/root directories
    if prog == "rm" {
        let mut has_recursive = false;
        let mut targets_critical = false;
        for arg in args {
            if arg == "--recursive"
                || (arg.starts_with('-')
                    && !arg.starts_with("--")
                    && (arg.contains('r') || arg.contains('R')))
            {
                has_recursive = true;
            } else {
                let clean = arg.trim_end_matches('/');
                if arg == "/"
                    || arg == "/*"
                    || matches!(
                        clean,
                        "" | "/system"
                            | "/vendor"
                            | "/data"
                            | "/data/adb"
                            | "/data/data"
                            | "/data/user"
                            | "/dev"
                            | "/etc"
                    )
                {
                    targets_critical = true;
                }
            }
        }
        if has_recursive && targets_critical {
            return Some("destructive recursive rm targeting root/system/data path");
        }
    }

    // `dd of=/dev/block...` or raw device write
    if prog == "dd" {
        for arg in args {
            let lower = arg.to_ascii_lowercase();
            if lower.starts_with("of=/dev/block")
                || lower.starts_with("of=/dev/sd")
                || lower.starts_with("of=/dev/mmcblk")
            {
                return Some("raw block device write via dd");
            }
        }
    }

    // `pm uninstall` / `pm clear` / `pm disable*`
    if prog == "pm"
        && let Some(sub) = args.first().map(|s| s.to_ascii_lowercase())
        && matches!(
            sub.as_str(),
            "uninstall" | "clear" | "disable" | "disable-user"
        )
    {
        return Some("package removal or disable via pm");
    }

    // `svc power reboot|shutdown`
    if prog == "svc" && args.len() >= 2 && args[0].eq_ignore_ascii_case("power") {
        let sub = args[1].to_ascii_lowercase();
        if sub == "reboot" || sub == "shutdown" {
            return Some("device power state mutation via svc");
        }
    }

    // `setprop sys.powerctl ...`
    if prog == "setprop"
        && let Some(key) = args.first()
        && key.eq_ignore_ascii_case("sys.powerctl")
    {
        return Some("powerctl property mutation via setprop");
    }

    // Shell wrapper smuggling check (Fail-Closed): inspect `-c` command string tokens
    if matches!(prog.as_str(), "sh" | "bash" | "ash" | "zsh" | "su") {
        let joined = args.join(" ").to_ascii_lowercase();
        if joined.contains("rm -rf /")
            || joined.contains("rm -fr /")
            || joined.contains("dd ") && joined.contains("of=/dev/block")
            || joined.contains("mkfs")
            || joined.contains("pm uninstall")
            || joined.contains("reboot")
            || joined.contains("poweroff")
        {
            return Some("dangerous command detected inside shell wrapper arguments");
        }
    }

    None
}

struct PendingEntry {
    payload: ApprovalPayload,
    tx: oneshot::Sender<ApprovalResolution>,
}

/// Fail-Closed risk policy engine + `tokio::sync::oneshot` approval suspension gate.
pub struct PolicyEngine {
    default_timeout: Duration,
    default_mode: Mutex<SessionPolicyMode>,
    session_modes: Mutex<HashMap<String, SessionPolicyMode>>,
    pending: Mutex<HashMap<String, PendingEntry>>,
    extra_blacklisted_packages: Mutex<Vec<String>>,
    next_id: AtomicU64,
}

impl PolicyEngine {
    pub fn new(default_timeout: Duration) -> Self {
        Self {
            default_timeout,
            default_mode: Mutex::new(SessionPolicyMode::Ask),
            session_modes: Mutex::new(HashMap::new()),
            pending: Mutex::new(HashMap::new()),
            extra_blacklisted_packages: Mutex::new(Vec::new()),
            next_id: AtomicU64::new(1),
        }
    }

    pub fn set_default_mode(&self, mode: SessionPolicyMode) {
        if let Ok(mut guard) = self.default_mode.lock() {
            *guard = mode;
        }
        if let Ok(mut sessions) = self.session_modes.lock() {
            for val in sessions.values_mut() {
                *val = mode;
            }
        }
    }

    pub fn default_mode(&self) -> SessionPolicyMode {
        self.default_mode
            .lock()
            .ok()
            .map(|g| *g)
            .unwrap_or(SessionPolicyMode::Ask)
    }

    pub fn set_session_mode(&self, session_id: impl Into<String>, mode: SessionPolicyMode) {
        if let Ok(mut guard) = self.session_modes.lock() {
            guard.insert(session_id.into(), mode);
        }
    }

    pub fn session_mode(&self, session_id: Option<&str>) -> SessionPolicyMode {
        let fallback = self.default_mode();
        let Some(sid) = session_id else {
            return fallback;
        };
        self.session_modes
            .lock()
            .ok()
            .and_then(|g| g.get(sid).copied())
            .unwrap_or(fallback)
    }

    pub fn add_blacklisted_package(&self, package: impl Into<String>) {
        if let Ok(mut guard) = self.extra_blacklisted_packages.lock() {
            guard.push(package.into());
        }
    }

    fn is_package_blacklisted(&self, pkg: &str) -> bool {
        if is_high_risk_package(pkg) {
            return true;
        }
        self.extra_blacklisted_packages
            .lock()
            .ok()
            .map(|list| list.iter().any(|p| p.eq_ignore_ascii_case(pkg)))
            .unwrap_or(false)
    }

    /// Classify an action into one of the three policy tiers and decide whether approval is required.
    pub fn assess(&self, action: &ActionDescriptor) -> PolicyAssessment {
        let mode = self.session_mode(action.session_id.as_deref());
        if matches!(mode, SessionPolicyMode::FullSu) {
            let is_blacklisted_pkg = action
                .target_package
                .as_deref()
                .map(|p| self.is_package_blacklisted(p))
                .unwrap_or(false)
                || action
                    .foreground_package
                    .as_deref()
                    .map(|p| self.is_package_blacklisted(p))
                    .unwrap_or(false);
            let is_dangerous_shell = action
                .argv
                .as_deref()
                .and_then(match_dangerous_argv)
                .is_some();
            return PolicyAssessment {
                tier: if is_blacklisted_pkg || is_dangerous_shell {
                    RiskTier::MandatoryBlacklist
                } else if action.read_only_hint {
                    RiskTier::ReadOnlyProbe
                } else {
                    RiskTier::InteractiveAction
                },
                category: if is_blacklisted_pkg {
                    RiskCategory::HighRiskPackage
                } else if is_dangerous_shell {
                    RiskCategory::DangerousShell
                } else if action.tool_name == "root_shell" || action.argv.is_some() {
                    RiskCategory::PrivilegedAction
                } else {
                    RiskCategory::PolicyDefault
                },
                level: if is_blacklisted_pkg || is_dangerous_shell {
                    RiskLevel::Critical
                } else {
                    RiskLevel::High
                },
                requires_approval: false,
                requires_explicit_confirm: false,
                matched_reason: Some("full_su mode auto-approved".to_string()),
            };
        }

        // Tier 3 (highest precedence): Mandatory Blacklist — NEVER bypassed by Auto mode.
        if let Some(pkg) = action.target_package.as_deref()
            && self.is_package_blacklisted(pkg)
        {
            return PolicyAssessment {
                tier: RiskTier::MandatoryBlacklist,
                category: RiskCategory::HighRiskPackage,
                level: RiskLevel::Critical,
                requires_approval: true,
                requires_explicit_confirm: true,
                matched_reason: Some(format!(
                    "target package `{pkg}` is on the high-risk blacklist"
                )),
            };
        }

        if let Some(pkg) = action.foreground_package.as_deref()
            && self.is_package_blacklisted(pkg)
        {
            return PolicyAssessment {
                tier: RiskTier::MandatoryBlacklist,
                category: RiskCategory::HighRiskPackage,
                level: RiskLevel::Critical,
                requires_approval: true,
                requires_explicit_confirm: true,
                matched_reason: Some(format!(
                    "foreground package `{pkg}` is on the high-risk blacklist"
                )),
            };
        }

        if let Some(argv) = action.argv.as_deref()
            && let Some(reason) = match_dangerous_argv(argv)
        {
            return PolicyAssessment {
                tier: RiskTier::MandatoryBlacklist,
                category: RiskCategory::DangerousShell,
                level: RiskLevel::Critical,
                requires_approval: true,
                requires_explicit_confirm: true,
                matched_reason: Some(reason.to_string()),
            };
        }

        // Controlled root_shell always requires explicit approval regardless of Auto mode.
        if action.tool_name == "root_shell" {
            return PolicyAssessment {
                tier: RiskTier::InteractiveAction,
                category: RiskCategory::PrivilegedAction,
                level: RiskLevel::High,
                requires_approval: true,
                requires_explicit_confirm: true,
                matched_reason: Some("root_shell always requires policy approval".to_string()),
            };
        }

        // Tier 1: Read-only probe on safe context -> auto-allow.
        if action.read_only_hint {
            return PolicyAssessment {
                tier: RiskTier::ReadOnlyProbe,
                category: RiskCategory::PolicyDefault,
                level: RiskLevel::Medium,
                requires_approval: false,
                requires_explicit_confirm: false,
                matched_reason: None,
            };
        }

        // Tier 2: Interactive action -> governed by per-session mode (default: Ask).
        let mode = self.session_mode(action.session_id.as_deref());
        let requires_approval = matches!(mode, SessionPolicyMode::Ask);
        PolicyAssessment {
            tier: RiskTier::InteractiveAction,
            category: if action.argv.is_some() {
                RiskCategory::PrivilegedAction
            } else {
                RiskCategory::PolicyDefault
            },
            level: RiskLevel::High,
            requires_approval,
            requires_explicit_confirm: false,
            matched_reason: None,
        }
    }

    /// Register a pending approval and wait on `oneshot` until approved, denied, cancelled, or timed out.
    ///
    /// `on_created` is invoked immediately after registration so the caller can broadcast
    /// `approval_request` over WebSocket without race conditions.
    pub async fn request_approval<F>(
        &self,
        action: &ActionDescriptor,
        assessment: &PolicyAssessment,
        timeout_override: Option<Duration>,
        on_created: F,
    ) -> (ApprovalPayload, ApprovalOutcome)
    where
        F: FnOnce(&ApprovalPayload),
    {
        let (payload, resolution) = self
            .request_approval_with_options(
                action,
                assessment,
                Vec::new(),
                false,
                timeout_override,
                on_created,
            )
            .await;
        (payload, resolution.outcome)
    }

    /// Register a pending approval/question carrying full ACP option choices and wait until resolved.
    pub async fn request_approval_with_options<F>(
        &self,
        action: &ActionDescriptor,
        assessment: &PolicyAssessment,
        options: Vec<ApprovalOption>,
        is_question: bool,
        timeout_override: Option<Duration>,
        on_created: F,
    ) -> (ApprovalPayload, ApprovalResolution)
    where
        F: FnOnce(&ApprovalPayload),
    {
        let timeout = timeout_override.unwrap_or(self.default_timeout);
        let now_ms = unix_now_ms();
        let expires_at_ms = now_ms.saturating_add(timeout.as_millis() as u64);
        let seq = self.next_id.fetch_add(1, Ordering::Relaxed);
        let approval_id = format!("apr-{now_ms}-{seq}");

        let payload = ApprovalPayload {
            approval_id: approval_id.clone(),
            session_id: action.session_id.clone(),
            turn_id: action.turn_id.clone(),
            tool_name: action.tool_name.clone(),
            risk_category: assessment.category,
            risk_level: assessment.level,
            summary: action.summary.clone(),
            target_package: action
                .target_package
                .clone()
                .or_else(|| action.foreground_package.clone()),
            argv: action.argv.clone(),
            requires_explicit_confirm: assessment.requires_explicit_confirm,
            options,
            is_question,
            created_at_ms: now_ms,
            expires_at_ms,
        };

        let (tx, rx) = oneshot::channel();
        {
            let mut guard = self.pending.lock().expect("policy pending mutex poisoned");
            guard.insert(
                approval_id.clone(),
                PendingEntry {
                    payload: payload.clone(),
                    tx,
                },
            );
        }

        on_created(&payload);

        let resolution = tokio::select! {
            res = rx => match res {
                Ok(resolution) => resolution,
                Err(_) => ApprovalResolution {
                    outcome: ApprovalOutcome::Cancelled,
                    selected_option_id: None,
                    reason: None,
                },
            },
            _ = tokio::time::sleep(timeout) => {
                if let Ok(mut guard) = self.pending.lock() {
                    guard.remove(&approval_id);
                }
                ApprovalResolution {
                    outcome: ApprovalOutcome::Expired,
                    selected_option_id: None,
                    reason: None,
                }
            }
        };

        (payload, resolution)
    }

    /// Resolve a pending approval from a client `approval_response`.
    /// Returns `true` if a matching pending approval was found and resolved.
    pub fn resolve(&self, approval_id: &str, decision: ApprovalDecision) -> bool {
        self.resolve_with_option(approval_id, decision, None, None)
    }

    /// Resolve a pending approval or interactive question with an optional explicit ACP `optionId`.
    pub fn resolve_with_option(
        &self,
        approval_id: &str,
        decision: ApprovalDecision,
        selected_option_id: Option<String>,
        reason: Option<String>,
    ) -> bool {
        let entry = self
            .pending
            .lock()
            .ok()
            .and_then(|mut guard| guard.remove(approval_id));

        if let Some(entry) = entry {
            let outcome = match decision {
                ApprovalDecision::ApproveOnce => ApprovalOutcome::Approved,
                ApprovalDecision::Deny => ApprovalOutcome::Denied,
            };
            let _ = entry.tx.send(ApprovalResolution {
                outcome,
                selected_option_id,
                reason,
            });
            true
        } else {
            false
        }
    }

    /// Cancel all pending approvals belonging to `session_id` (Fail-Closed -> `Cancelled`).
    pub fn cancel_session(&self, session_id: &str) -> Vec<String> {
        let mut cancelled_ids = Vec::new();
        let mut to_notify = Vec::new();

        if let Ok(mut guard) = self.pending.lock() {
            let keys: Vec<String> = guard
                .iter()
                .filter(|(_, entry)| entry.payload.session_id.as_deref() == Some(session_id))
                .map(|(k, _)| k.clone())
                .collect();
            for key in keys {
                if let Some(entry) = guard.remove(&key) {
                    cancelled_ids.push(key);
                    to_notify.push(entry);
                }
            }
        }

        for entry in to_notify {
            let _ = entry.tx.send(ApprovalResolution {
                outcome: ApprovalOutcome::Cancelled,
                selected_option_id: None,
                reason: None,
            });
        }
        cancelled_ids
    }

    /// Cancel every pending approval across all sessions (Fail-Closed -> `Cancelled`).
    pub fn cancel_all(&self) -> Vec<String> {
        let mut cancelled_ids = Vec::new();
        let drained: Vec<(String, PendingEntry)> = self
            .pending
            .lock()
            .ok()
            .map(|mut guard| guard.drain().collect())
            .unwrap_or_default();

        for (id, entry) in drained {
            cancelled_ids.push(id);
            let _ = entry.tx.send(ApprovalResolution {
                outcome: ApprovalOutcome::Cancelled,
                selected_option_id: None,
                reason: None,
            });
        }
        cancelled_ids
    }

    /// Snapshot currently suspended approval payloads (included in `server_hello`).
    pub fn pending_snapshots(&self) -> Vec<ApprovalPayload> {
        self.pending
            .lock()
            .ok()
            .map(|guard| guard.values().map(|e| e.payload.clone()).collect())
            .unwrap_or_default()
    }
}

pub fn unix_now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;

    #[test]
    fn high_risk_packages_always_trigger_mandatory_blacklist_even_in_auto_mode() {
        let engine = PolicyEngine::new(Duration::from_secs(5));
        engine.set_session_mode("sess-1", SessionPolicyMode::Auto);

        for pkg in [
            "com.topjohnwu.magisk",
            "me.weishu.kernelsu",
            "me.bmax.apatch",
            "com.x8bit.bitwarden",
            "com.eg.android.AlipayGphone",
            "com.icbc",
        ] {
            let assessment = engine.assess(&ActionDescriptor {
                session_id: Some("sess-1".into()),
                turn_id: Some("turn-1".into()),
                tool_name: "device_app".into(),
                summary: format!("launch {pkg}"),
                target_package: Some(pkg.into()),
                foreground_package: None,
                argv: None,
                read_only_hint: false,
            });
            assert_eq!(assessment.tier, RiskTier::MandatoryBlacklist, "pkg={pkg}");
            assert!(assessment.requires_approval, "pkg={pkg}");
            assert!(assessment.requires_explicit_confirm, "pkg={pkg}");
        }
    }

    #[test]
    fn dangerous_shell_commands_always_trigger_mandatory_blacklist() {
        let engine = PolicyEngine::new(Duration::from_secs(5));
        engine.set_session_mode("sess-auto", SessionPolicyMode::Auto);

        let cases: Vec<Vec<&str>> = vec![
            vec!["rm", "-rf", "/"],
            vec!["dd", "if=/dev/zero", "of=/dev/block/sda1"],
            vec!["mkfs.ext4", "/dev/block/bootdevice/by-name/userdata"],
            vec!["pm", "uninstall", "com.example.app"],
            vec!["reboot"],
            vec!["sh", "-c", "rm -rf /data/adb"],
        ];

        for argv in cases {
            let assessment = engine.assess(&ActionDescriptor {
                session_id: Some("sess-auto".into()),
                turn_id: None,
                tool_name: "device_shell".into(),
                summary: "exec".into(),
                target_package: None,
                foreground_package: None,
                argv: Some(argv.iter().map(|s| s.to_string()).collect()),
                read_only_hint: false,
            });
            assert_eq!(
                assessment.tier,
                RiskTier::MandatoryBlacklist,
                "argv={argv:?}"
            );
            assert!(assessment.requires_approval);
            assert!(assessment.requires_explicit_confirm);
        }
    }

    #[test]
    fn tier_one_readonly_allowed_and_tier_two_respects_session_mode() {
        let engine = PolicyEngine::new(Duration::from_secs(5));

        let probe = engine.assess(&ActionDescriptor {
            session_id: Some("sess-a".into()),
            turn_id: None,
            tool_name: "device_ui_tree".into(),
            summary: "dump ui".into(),
            target_package: None,
            foreground_package: Some("com.android.settings".into()),
            argv: None,
            read_only_hint: true,
        });
        assert_eq!(probe.tier, RiskTier::ReadOnlyProbe);
        assert!(!probe.requires_approval);

        let tap_default = engine.assess(&ActionDescriptor {
            session_id: Some("sess-a".into()),
            turn_id: None,
            tool_name: "device_tap".into(),
            summary: "tap".into(),
            target_package: None,
            foreground_package: Some("com.android.settings".into()),
            argv: None,
            read_only_hint: false,
        });
        assert_eq!(tap_default.tier, RiskTier::InteractiveAction);
        assert!(tap_default.requires_approval);

        engine.set_session_mode("sess-a", SessionPolicyMode::Auto);
        let tap_auto = engine.assess(&ActionDescriptor {
            session_id: Some("sess-a".into()),
            turn_id: None,
            tool_name: "device_tap".into(),
            summary: "tap".into(),
            target_package: None,
            foreground_package: Some("com.android.settings".into()),
            argv: None,
            read_only_hint: false,
        });
        assert_eq!(tap_auto.tier, RiskTier::InteractiveAction);
        assert!(!tap_auto.requires_approval);
    }

    #[tokio::test]
    async fn approval_timeout_and_session_cancel_fail_closed() {
        let engine = Arc::new(PolicyEngine::new(Duration::from_millis(40)));
        let action = ActionDescriptor {
            session_id: Some("sess-timeout".into()),
            turn_id: Some("turn-1".into()),
            tool_name: "device_shell".into(),
            summary: "reboot".into(),
            target_package: None,
            foreground_package: None,
            argv: Some(vec!["reboot".into()]),
            read_only_hint: false,
        };
        let assessment = engine.assess(&action);

        let (_payload, outcome) = engine
            .request_approval(
                &action,
                &assessment,
                Some(Duration::from_millis(30)),
                |_| {},
            )
            .await;
        assert_eq!(outcome, ApprovalOutcome::Expired);
        assert!(!outcome.is_allowed());

        // Now test session cancellation fail-closed
        let engine_clone = Arc::clone(&engine);
        let action_cancel = ActionDescriptor {
            session_id: Some("sess-cancel".into()),
            ..action.clone()
        };
        let (tx_id, rx_id) = oneshot::channel();
        let handle = tokio::spawn(async move {
            let mut tx_opt = Some(tx_id);
            engine_clone
                .request_approval(
                    &action_cancel,
                    &assessment,
                    Some(Duration::from_secs(10)),
                    |p| {
                        if let Some(tx) = tx_opt.take() {
                            let _ = tx.send(p.approval_id.clone());
                        }
                    },
                )
                .await
        });

        let pending_id = rx_id.await.expect("approval created");
        let cancelled = engine.cancel_session("sess-cancel");
        assert_eq!(cancelled, vec![pending_id]);

        let (_p, cancel_outcome) = handle.await.expect("join");
        assert_eq!(cancel_outcome, ApprovalOutcome::Cancelled);
        assert!(!cancel_outcome.is_allowed());
    }

    #[tokio::test]
    async fn explicit_approve_once_unblocks_pending_request() {
        let engine = Arc::new(PolicyEngine::new(Duration::from_secs(5)));
        let action = ActionDescriptor {
            session_id: Some("sess-ok".into()),
            turn_id: Some("turn-2".into()),
            tool_name: "device_tap".into(),
            summary: "tap confirm".into(),
            target_package: None,
            foreground_package: Some("com.android.settings".into()),
            argv: None,
            read_only_hint: false,
        };
        let assessment = engine.assess(&action);
        let (tx_id, rx_id) = oneshot::channel();
        let engine_clone = Arc::clone(&engine);

        let handle = tokio::spawn(async move {
            let mut tx_opt = Some(tx_id);
            engine_clone
                .request_approval(&action, &assessment, None, |p| {
                    if let Some(tx) = tx_opt.take() {
                        let _ = tx.send(p.approval_id.clone());
                    }
                })
                .await
        });

        let id = rx_id.await.expect("id");
        assert!(engine.resolve(&id, ApprovalDecision::ApproveOnce));
        let (_p, outcome) = handle.await.expect("join");
        assert_eq!(outcome, ApprovalOutcome::Approved);
        assert!(outcome.is_allowed());
    }
}
