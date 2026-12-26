// Prevents an additional console window on Windows in release; keep the desktop entry point.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

fn main() {
    ps5_dump_forge_gui::run();
}
