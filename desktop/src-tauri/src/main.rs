// بسّام لسطح المكتب: نافذة واحدة تعرض https://bassam.social بمحرّك الويب في النظام.
//
// الأمان: صفحة الموقع لا تملك أيّ صلاحية على التطبيق أو النظام (لا IPC، لا أوامر)،
// وكلّ رابط خارج bassam.social يُفتح في متصفّح المستخدم لا داخل التطبيق.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use tauri::{
    menu::{CheckMenuItem, Menu, MenuItem, PredefinedMenuItem},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
    webview::{NewWindowResponse, PermissionKind, PermissionResponse},
    AppHandle, Manager, WebviewUrl, WebviewWindowBuilder, WindowEvent,
};
use tauri_plugin_autostart::{MacosLauncher, ManagerExt as _};
use tauri_plugin_global_shortcut::{Code, GlobalShortcutExt, Modifiers, Shortcut, ShortcutState};
use tauri_plugin_opener::OpenerExt;
use tauri_plugin_window_state::StateFlags;
use url::Url;

const HOME_URL: &str = "https://bassam.social/";
const HOST: &str = "bassam.social";
const MAIN: &str = "main";

/// هل يبقى الرابط داخل التطبيق؟ فقط bassam.social ونطاقاته الفرعية (مثل media.bassam.social).
fn is_internal(url: &Url) -> bool {
    match url.scheme() {
        "https" => url
            .host_str()
            .is_some_and(|h| h == HOST || h.ends_with(".bassam.social")),
        "about" | "blob" | "data" => true,
        _ => false,
    }
}

/// يفتح الرابط في متصفّح النظام. لا يُفتح إلّا http/https/mailto كي لا يشغّل الموقع برامج أخرى.
fn open_external(app: &AppHandle, url: &Url) {
    if matches!(url.scheme(), "http" | "https" | "mailto") {
        let _ = app.opener().open_url(url.as_str(), None::<&str>);
    }
}

/// لينكس: نتّصل مباشرةً بقرار التنقّل في WebKit لأنه يميّز نقرة المستخدم على رابط من التحميل
/// التلقائي. معالج Tauri العامّ يرى كلّ تحميل بلا تمييز، ومنها الإطارات داخل الصفحة مثل مربّع
/// تحقّق Cloudflare، فكان يرسلها إلى المتصفّح ويكسرها.
#[cfg(target_os = "linux")]
mod linux_links {
    use super::{is_internal, open_external};
    use tauri::{AppHandle, WebviewWindow};
    use url::Url;
    use webkit2gtk::glib::prelude::Cast;
    use webkit2gtk::{
        NavigationPolicyDecision, NavigationPolicyDecisionExt, NavigationType, PolicyDecisionExt,
        PolicyDecisionType, URIRequestExt, WebViewExt,
    };

    pub fn attach(window: &WebviewWindow, app: AppHandle) {
        let _ = window.with_webview(move |wv| {
            wv.inner().connect_decide_policy(move |_view, decision, kind| {
                if kind != PolicyDecisionType::NavigationAction {
                    return false;
                }
                let Some(nav) = decision
                    .downcast_ref::<NavigationPolicyDecision>()
                    .and_then(|d| d.navigation_action())
                else {
                    return false;
                };
                let Some(url) = nav
                    .request()
                    .and_then(|r| r.uri())
                    .and_then(|u| Url::parse(&u).ok())
                else {
                    return false;
                };
                // نقرة المستخدم على رابط خارجي: إلى المتصفّح. ما سوى ذلك يُترك لـ WebKit.
                if !is_internal(&url)
                    && nav.navigation_type() == NavigationType::LinkClicked
                    && nav.is_user_gesture()
                {
                    open_external(&app, &url);
                    decision.ignore();
                    return true;
                }
                false
            });
        });
    }
}

fn show_main(app: &AppHandle) {
    if let Some(w) = app.get_webview_window(MAIN) {
        let _ = w.show();
        let _ = w.unminimize();
        let _ = w.set_focus();
    }
}

fn toggle_main(app: &AppHandle) {
    if let Some(w) = app.get_webview_window(MAIN) {
        if w.is_visible().unwrap_or(false) && !w.is_minimized().unwrap_or(false) {
            let _ = w.hide();
        } else {
            show_main(app);
        }
    }
}

fn go_home(app: &AppHandle) {
    if let Some(w) = app.get_webview_window(MAIN) {
        let _ = w.navigate(HOME_URL.parse().expect("valid home url"));
    }
    show_main(app);
}

fn reload(app: &AppHandle) {
    if let Some(w) = app.get_webview_window(MAIN) {
        let _ = w.reload();
    }
}

fn main() {
    tauri::Builder::default()
        // يجب أن يكون أوّل إضافة: تشغيل التطبيق مرّة ثانية يُظهر النافذة الموجودة بدل فتح نسخة جديدة
        .plugin(tauri_plugin_single_instance::init(|app, _argv, _cwd| {
            show_main(app);
        }))
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_autostart::init(
            MacosLauncher::LaunchAgent,
            Some(vec!["--hidden"]),
        ))
        .plugin(
            tauri_plugin_global_shortcut::Builder::new()
                .with_handler(|app, _shortcut, event| {
                    if event.state == ShortcutState::Pressed {
                        toggle_main(app);
                    }
                })
                .build(),
        )
        .plugin(
            // يحفظ حجم النافذة وموضعها؛ أمّا الظهور فيقرّره الخيار --hidden
            tauri_plugin_window_state::Builder::new()
                .with_state_flags(StateFlags::all() & !StateFlags::VISIBLE)
                .build(),
        )
        .setup(|app| {
            let handle = app.handle().clone();

            // --hidden: عند التشغيل التلقائي مع بدء النظام يبدأ التطبيق في شريط النظام دون نافذة
            let hidden = std::env::args().any(|a| a == "--hidden");

            let popup_handle = handle.clone();
            let builder = WebviewWindowBuilder::new(
                app,
                MAIN,
                WebviewUrl::External(HOME_URL.parse().expect("valid home url")),
            )
            .title("بسّام")
            .inner_size(1100.0, 760.0)
            .min_inner_size(380.0, 480.0)
            .center()
            .visible(!hidden)
            .zoom_hotkeys_enabled(true)
            // الإشعارات مسموحة (الصفحة دائماً من bassam.social)؛ الكاميرا والميكروفون يسأل عنهما
            // WebKit المستخدمَ كالمعتاد، وما سواها مرفوض.
            .on_permission_request(|_, kind| match kind {
                PermissionKind::Notifications => PermissionResponse::Allow,
                PermissionKind::Microphone | PermissionKind::Camera => PermissionResponse::Default,
                _ => PermissionResponse::Deny,
            })
            // الروابط التي تطلب نافذة جديدة (target=_blank): الداخلية تُفتح في النافذة نفسها
            // والخارجية في المتصفّح. لا تُنشأ نوافذ إضافية أبداً.
            .on_new_window(move |url, _features| {
                if is_internal(&url) {
                    if let Some(w) = popup_handle.get_webview_window(MAIN) {
                        let _ = w.navigate(url);
                    }
                } else {
                    open_external(&popup_handle, &url);
                }
                NewWindowResponse::Deny
            });

            // الأنظمة الأخرى: لا يعرف المعالج العامّ إطاراً من صفحة، فيُسمح بخدمة التحقّق (Cloudflare) صراحةً
            #[cfg(not(target_os = "linux"))]
            let builder = {
                let nav_handle = handle.clone();
                builder.on_navigation(move |url| {
                    if is_internal(url) || url.host_str() == Some("challenges.cloudflare.com") {
                        true
                    } else {
                        open_external(&nav_handle, url);
                        false
                    }
                })
            };

            let window = builder.build()?;

            #[cfg(target_os = "linux")]
            linux_links::attach(&window, handle.clone());

            // قائمة شريط النظام
            let autostart_on = handle.autolaunch().is_enabled().unwrap_or(false);
            let toggle_i = MenuItem::with_id(app, "toggle", "إظهار / إخفاء بسّام", true, None::<&str>)?;
            let home_i = MenuItem::with_id(app, "home", "الصفحة الرئيسية", true, None::<&str>)?;
            let reload_i = MenuItem::with_id(app, "reload", "إعادة التحميل", true, None::<&str>)?;
            let autostart_i = CheckMenuItem::with_id(
                app,
                "autostart",
                "التشغيل مع بدء النظام",
                true,
                autostart_on,
                None::<&str>,
            )?;
            let quit_i = MenuItem::with_id(app, "quit", "خروج", true, None::<&str>)?;
            let menu = Menu::with_items(
                app,
                &[
                    &toggle_i,
                    &home_i,
                    &reload_i,
                    &PredefinedMenuItem::separator(app)?,
                    &autostart_i,
                    &PredefinedMenuItem::separator(app)?,
                    &quit_i,
                ],
            )?;

            let autostart_item = autostart_i.clone();
            TrayIconBuilder::with_id("main")
                .icon(app.default_window_icon().expect("bundle icon").clone())
                .tooltip("بسّام")
                .menu(&menu)
                .show_menu_on_left_click(false)
                .on_menu_event(move |app, event| match event.id.as_ref() {
                    "toggle" => toggle_main(app),
                    "home" => go_home(app),
                    "reload" => reload(app),
                    "autostart" => {
                        let al = app.autolaunch();
                        let want = !al.is_enabled().unwrap_or(false);
                        let _ = if want { al.enable() } else { al.disable() };
                        let _ = autostart_item.set_checked(al.is_enabled().unwrap_or(false));
                    }
                    "quit" => app.exit(0),
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        toggle_main(tray.app_handle());
                    }
                })
                .build(app)?;

            // Ctrl+Shift+B لإظهار النافذة وإخفائها من أي مكان. قد لا يعمل في Wayland: لا بأس.
            let shortcut = Shortcut::new(Some(Modifiers::CONTROL | Modifiers::SHIFT), Code::KeyB);
            if let Err(e) = handle.global_shortcut().register(shortcut) {
                eprintln!("bassam: global shortcut unavailable: {e}");
            }

            Ok(())
        })
        // زرّ الإغلاق يُخفي النافذة إلى شريط النظام كي تبقى الإشعارات تصل؛ الخروج من قائمة الشريط
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                if window.label() == MAIN {
                    let _ = window.hide();
                    api.prevent_close();
                }
            }
        })
        .run(tauri::generate_context!())
        .expect("error while running bassam");
}
