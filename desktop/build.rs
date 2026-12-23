//! The screen picker inside libwebrtc uses GIO but leaves linking it to us.

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    if std::env::var("CARGO_CFG_TARGET_OS").is_ok_and(|os| os == "linux") {
        for library in ["gio-2.0", "gobject-2.0", "glib-2.0"] {
            // As an argument it comes after libwebrtc, which linkers that read once depend on.
            println!("cargo:rustc-link-arg=-l{library}");
        }
    }
}
