//! Native Windows system tray icon & context menu for `agyd.exe serve`.

use crate::webui::{
    WebUiState, copy_text_to_clipboard, is_autostart_enabled, open_webui_in_browser,
    set_autostart_enabled,
};
use std::sync::Arc;
use tokio::sync::watch;
use tray_icon::menu::{CheckMenuItem, Menu, MenuEvent, MenuItem, PredefinedMenuItem};
use tray_icon::{Icon, MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    DispatchMessageW, GetMessageW, MSG, TranslateMessage,
};

/// Spawn the Windows system tray icon on a dedicated OS thread with a Win32 message loop.
pub fn spawn_tray_thread(state: Arc<WebUiState>, shutdown_tx: watch::Sender<bool>) {
    let _ = std::thread::Builder::new()
        .name("agyd-tray".to_string())
        .spawn(move || {
            if let Err(err) = run_tray_loop(state, shutdown_tx) {
                tracing::warn!(error = %err, "Windows system tray exited");
            }
        });
}

fn run_tray_loop(state: Arc<WebUiState>, shutdown_tx: watch::Sender<bool>) -> anyhow::Result<()> {
    let icon = build_tray_icon()?;
    let menu = Menu::new();
    let item_open = MenuItem::new("打开管理面板 (WebUI)", true, None);
    let item_copy = MenuItem::new("复制扫码配对链接", true, None);
    let item_autostart = CheckMenuItem::new("开机自动静默启动", true, is_autostart_enabled(), None);
    let item_quit = MenuItem::new("退出 agyd", true, None);

    menu.append(&item_open)?;
    menu.append(&item_copy)?;
    menu.append(&item_autostart)?;
    menu.append(&PredefinedMenuItem::separator())?;
    menu.append(&item_quit)?;

    let tooltip = format!(
        "agyd 远程节点 · WS :{} · WebUI :{}",
        state.ws_addr.port(),
        state.webui_port
    );
    let _tray = TrayIconBuilder::new()
        .with_menu(Box::new(menu))
        .with_tooltip(tooltip)
        .with_icon(icon)
        .build()?;

    let open_id = item_open.id().clone();
    let copy_id = item_copy.id().clone();
    let autostart_id = item_autostart.id().clone();
    let quit_id = item_quit.id().clone();

    let state_menu = Arc::clone(&state);
    let shutdown_menu = shutdown_tx.clone();
    MenuEvent::set_event_handler(Some(move |event: MenuEvent| {
        if event.id == open_id {
            open_webui_in_browser(state_menu.webui_port);
        } else if event.id == copy_id {
            let uri = state_menu.pairing_uri();
            copy_text_to_clipboard(&uri);
        } else if event.id == autostart_id {
            let next = !is_autostart_enabled();
            let wd = state_menu
                .work_dir
                .read()
                .map(|g| g.clone())
                .unwrap_or_default();
            let _ = set_autostart_enabled(next, &state_menu.config_path, &wd);
        } else if event.id == quit_id {
            let _ = shutdown_menu.send(true);
            std::process::exit(0);
        }
    }));

    let webui_port = state.webui_port;
    TrayIconEvent::set_event_handler(Some(move |event: TrayIconEvent| {
        if let TrayIconEvent::Click {
            button: MouseButton::Left,
            button_state: MouseButtonState::Up,
            ..
        } = event
        {
            open_webui_in_browser(webui_port);
        }
    }));

    // Standard Win32 message loop required for tray-icon click & menu dispatch.
    unsafe {
        let mut msg: MSG = std::mem::zeroed();
        while GetMessageW(&mut msg, std::ptr::null_mut(), 0, 0) > 0 {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
    }
    Ok(())
}

/// Generate a crisp 32x32 RGBA `agyd` icon (`#1E293B` squircle + `#4F8FF7` `>` + `#F0F6FC` `_`).
fn build_tray_icon() -> anyhow::Result<Icon> {
    const W: usize = 32;
    const H: usize = 32;
    const SS: usize = 2;

    fn dist_seg(px: f32, py: f32, ax: f32, ay: f32, bx: f32, by: f32) -> f32 {
        let vx = bx - ax;
        let vy = by - ay;
        let wx = px - ax;
        let wy = py - ay;
        let c1 = vx * wx + vy * wy;
        if c1 <= 0.0 {
            return (px - ax).hypot(py - ay);
        }
        let c2 = vx * vx + vy * vy;
        if c2 <= c1 {
            return (px - bx).hypot(py - by);
        }
        let t = c1 / c2;
        (px - (ax + t * vx)).hypot(py - (ay + t * vy))
    }

    fn sdf_round_rect(px: f32, py: f32, cx: f32, cy: f32, hw: f32, hh: f32, r: f32) -> f32 {
        let qx = (px - cx).abs() - (hw - r);
        let qy = (py - cy).abs() - (hh - r);
        qx.max(0.0).hypot(qy.max(0.0)) + qx.max(qy).min(0.0) - r
    }

    let half_stroke = 3.8_f32;
    let mut rgba = vec![0u8; W * H * 4];
    for y in 0..H {
        for x in 0..W {
            let mut r_acc = 0.0_f32;
            let mut g_acc = 0.0_f32;
            let mut b_acc = 0.0_f32;
            let mut a_acc = 0.0_f32;
            for sy in 0..SS {
                for sx in 0..SS {
                    let px = (x as f32 + (sx as f32 + 0.5) / SS as f32) * (108.0 / W as f32);
                    let py = (y as f32 + (sy as f32 + 0.5) / SS as f32) * (108.0 / H as f32);
                    let d_rect = sdf_round_rect(px, py, 54.0, 54.0, 52.0, 52.0, 24.0);
                    if d_rect > 1.2 {
                        continue;
                    }
                    let bg_a = ((1.2 - d_rect) / 1.2).clamp(0.0, 1.0);
                    let t = ((px * 0.35 + py * 0.65) / 108.0).clamp(0.0, 1.0);
                    let mut cr = 37.0 * (1.0 - t) + 20.0 * t;
                    let mut cg = 51.0 * (1.0 - t) + 28.0 * t;
                    let mut cb = 73.0 * (1.0 - t) + 43.0 * t;

                    let d_chev = dist_seg(px, py, 34.0, 39.0, 52.5, 54.0)
                        .min(dist_seg(px, py, 52.5, 54.0, 34.0, 69.0))
                        - half_stroke;
                    if d_chev < 1.2 {
                        let ca = ((1.2 - d_chev) / 1.2).clamp(0.0, 1.0);
                        cr = cr * (1.0 - ca) + 79.0 * ca;
                        cg = cg * (1.0 - ca) + 143.0 * ca;
                        cb = cb * (1.0 - ca) + 247.0 * ca;
                    }

                    let d_cur = dist_seg(px, py, 56.0, 67.0, 74.5, 67.0) - half_stroke;
                    if d_cur < 1.2 {
                        let ca = ((1.2 - d_cur) / 1.2).clamp(0.0, 1.0);
                        cr = cr * (1.0 - ca) + 240.0 * ca;
                        cg = cg * (1.0 - ca) + 246.0 * ca;
                        cb = cb * (1.0 - ca) + 252.0 * ca;
                    }

                    r_acc += cr * bg_a;
                    g_acc += cg * bg_a;
                    b_acc += cb * bg_a;
                    a_acc += bg_a;
                }
            }
            let a = a_acc / (SS * SS) as f32;
            if a > 1e-4 {
                let idx = (y * W + x) * 4;
                rgba[idx] = (r_acc / a_acc).round().clamp(0.0, 255.0) as u8;
                rgba[idx + 1] = (g_acc / a_acc).round().clamp(0.0, 255.0) as u8;
                rgba[idx + 2] = (b_acc / a_acc).round().clamp(0.0, 255.0) as u8;
                rgba[idx + 3] = (a * 255.0).round().clamp(0.0, 255.0) as u8;
            }
        }
    }
    Icon::from_rgba(rgba, W as u32, H as u32).map_err(|e| anyhow::anyhow!("icon build failed: {e}"))
}
