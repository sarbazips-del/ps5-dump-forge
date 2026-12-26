//! Android-only bridge to the Kotlin update/installer plugin. The desktop/PS5 transports never use it.
use tauri::AppHandle;
#[cfg(target_os = "android")]
use tauri::Manager;

#[cfg(target_os = "android")]
struct Native(tauri::plugin::PluginHandle<tauri::Wry>);

#[cfg(target_os = "android")]
pub fn plugin() -> tauri::plugin::TauriPlugin<tauri::Wry> {
    tauri::plugin::Builder::new("android-update")
        .setup(|app, api| {
            let handle = api.register_android_plugin(
                "io.github.quer3q.ps5_dump_forge",
                "AndroidUpdatePlugin",
            )?;
            app.manage(Native(handle));
            Ok(())
        })
        .build()
}

#[cfg(target_os = "android")]
async fn call(
    app: &AppHandle,
    command: &str,
    payload: serde_json::Value,
) -> Result<serde_json::Value, String> {
    let native = app.try_state::<Native>().ok_or("unsupported")?;
    native
        .0
        .run_mobile_plugin_async(command, payload)
        .await
        .map_err(|e| match e {
            tauri::plugin::mobile::PluginInvokeError::InvokeRejected(e) => {
                e.code.or(e.message).unwrap_or_else(|| "unsupported".into())
            }
            e => e.to_string(),
        })
}

#[cfg(not(target_os = "android"))]
async fn call(
    _app: &AppHandle,
    _command: &str,
    _payload: serde_json::Value,
) -> Result<serde_json::Value, String> {
    Err("unsupported".into())
}

#[tauri::command]
pub async fn android_update_info(app: AppHandle) -> Result<serde_json::Value, String> {
    call(&app, "info", serde_json::json!({})).await
}

#[tauri::command]
pub async fn android_update_download(
    app: AppHandle,
    version: String,
    checksum: String,
    size: u64,
) -> Result<serde_json::Value, String> {
    call(
        &app,
        "download",
        serde_json::json!({ "version": version, "checksum": checksum, "size": size }),
    )
    .await
}

#[tauri::command]
pub async fn android_update_install(
    app: AppHandle,
    version: String,
    checksum: String,
    size: u64,
) -> Result<serde_json::Value, String> {
    call(
        &app,
        "install",
        serde_json::json!({ "version": version, "checksum": checksum, "size": size }),
    )
    .await
}

#[tauri::command]
pub async fn android_update_cancel(app: AppHandle) -> Result<serde_json::Value, String> {
    call(&app, "cancel", serde_json::json!({})).await
}

#[tauri::command]
pub async fn android_update_checksum(
    app: AppHandle,
    version: String,
) -> Result<serde_json::Value, String> {
    call(&app, "checksum", serde_json::json!({ "version": version })).await
}

#[tauri::command]
pub async fn android_update_status(app: AppHandle) -> Result<serde_json::Value, String> {
    call(&app, "status", serde_json::json!({})).await
}

#[cfg(target_os = "android")]
pub async fn open_repo(app: &AppHandle) -> Result<(), String> {
    call(app, "openRepo", serde_json::json!({}))
        .await
        .map(|_| ())
}
