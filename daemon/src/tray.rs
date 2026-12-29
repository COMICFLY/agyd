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

/// Generate a crisp 32x32 RGBA emerald rounded badge with a white "A" glyph in memory.
fn build_tray_icon() -> anyhow::Result<Icon> {
    const W: usize = 32;
    const H: usize = 32;
    let mut rgba = vec![0u8; W * H * 4];
    for y in 0..H {
        for x in 0..W {
            let idx = (y * W + x) * 4;
            let fx = x as f32 - 15.5;
            let fy = y as f32 - 15.5;
            let dist = (fx * fx + fy * fy).sqrt();
            if dist <= 14.5 {
                // Emerald gradient background (#10b981 -> #059669)
                let t = (y as f32 / H as f32).clamp(0.0, 1.0);
                rgba[idx] = (16.0 * (1.0 - t) + 5.0 * t) as u8;
                rgba[idx + 1] = (185.0 * (1.0 - t) + 150.0 * t) as u8;
                rgba[idx + 2] = (129.0 * (1.0 - t) + 105.0 * t) as u8;
                rgba[idx + 3] = 255;

                // Minimalist crisp "A" glyph
                let ny = y as i32;
                let nx = x as i32;
                let in_left = (7..=24).contains(&ny)
                    && ((nx - (16 - (ny - 7) * 7 / 17)).abs() <= 1);
                let in_right = (7..=24).contains(&ny)
                    && ((nx - (16 + (ny - 7) * 7 / 17)).abs() <= 1);
                let in_bar = (18..=20).contains(&ny) && (12..=20).contains(&nx);
                if in_left || in_right || in_bar {
                    rgba[idx] = 255;
                    rgba[idx + 1] = 255;
                    rgba[idx + 2] = 255;
                    rgba[idx + 3] = 255;
                }
            }
        }
    }
    Icon::from_rgba(rgba, W as u32, H as u32).map_err(|e| anyhow::anyhow!("icon build failed: {e}"))
}
