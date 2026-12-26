//! Android's app-owned volumes and Storage Access Framework bridge. Public storage is copied
//! into a managed folder for Rust's filesystem operations; exports use Android's document picker.
use std::path::PathBuf;
use tauri::AppHandle;
#[cfg(target_os = "android")]
use tauri::Manager;

#[cfg(target_os = "android")]
struct Native(tauri::plugin::PluginHandle<tauri::Wry>);

#[cfg(target_os = "android")]
pub fn plugin() -> tauri::plugin::TauriPlugin<tauri::Wry> {
    tauri::plugin::Builder::new("android-files")
        .setup(|app, api| {
            let handle = api
                .register_android_plugin("io.github.quer3q.ps5_dump_forge", "AndroidFilesPlugin")?;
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

#[derive(Default)]
pub struct Roots {
    pub home: Option<PathBuf>,
    pub volumes: Vec<PathBuf>,
}

pub async fn roots(app: &AppHandle) -> Result<Roots, String> {
    let value = call(app, "roots", serde_json::json!({})).await?;
    let path = |v: &serde_json::Value| {
        v.as_str()
            .filter(|p| PathBuf::from(p).is_absolute())
            .map(PathBuf::from)
    };
    let home = value.get("home").and_then(path);
    let volumes = value
        .get("volumes")
        .and_then(serde_json::Value::as_array)
        .map(|v| v.iter().filter_map(path).collect())
        .unwrap_or_default();
    Ok(Roots { home, volumes })
}

#[cfg(target_os = "android")]
pub async fn confine(app: &AppHandle, path: &std::path::Path) -> Result<(), String> {
    if path
        .components()
        .any(|c| c == std::path::Component::ParentDir)
    {
        return Err("permission".into());
    }
    let roots = roots(app).await?;
    let real = dunce::canonicalize(path).map_err(|e| e.to_string())?;
    if roots
        .home
        .iter()
        .chain(&roots.volumes)
        .any(|r| path.starts_with(r) && real.starts_with(r))
    {
        Ok(())
    } else {
        Err("permission".into())
    }
}

#[tauri::command]
pub async fn android_files_pick(
    app: AppHandle,
    directory: bool,
    multiple: bool,
    destination: Option<String>,
) -> Result<Vec<PathBuf>, String> {
    let value = call(
        &app,
        "pick",
        serde_json::json!({ "directory": directory, "multiple": multiple, "destination": destination }),
    )
    .await?;
    let paths = value
        .get("paths")
        .and_then(serde_json::Value::as_array)
        .ok_or("invalid")?;
    paths
        .iter()
        .map(|v| {
            v.as_str()
                .filter(|p| PathBuf::from(p).is_absolute())
                .map(PathBuf::from)
                .ok_or_else(|| "invalid".into())
        })
        .collect()
}

#[tauri::command]
pub async fn android_files_export(app: AppHandle, path: String) -> Result<bool, String> {
    if !PathBuf::from(&path).is_absolute() {
        return Err("invalid".into());
    }
    let value = call(&app, "export", serde_json::json!({ "path": path })).await?;
    value
        .get("saved")
        .and_then(serde_json::Value::as_bool)
        .ok_or_else(|| "invalid".into())
}
