//! Gives the program its icon and its name in Explorer, in Task Manager's list of what starts at
//! login, and in the SmartScreen prompt.

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    println!("cargo:rerun-if-changed=../../packaging/icons/remosa.ico");
    #[cfg(windows)]
    resources::embed();
}

#[cfg(windows)]
mod resources {
    pub fn embed() {
        // The build script runs on the machine that builds; what it builds for is in the environment.
        if std::env::var("CARGO_CFG_TARGET_OS").as_deref() != Ok("windows") {
            return;
        }
        let mut resource = winresource::WindowsResource::new();
        resource
            .set_icon("../../packaging/icons/remosa.ico")
            // Windows shows these in the places a person looks: the file's properties, the list of programs that
            // start at login ("Name" and "Publisher"), and the prompt before an unknown program runs.
            .set("ProductName", "Remosa")
            .set("FileDescription", "Remosa")
            .set("InternalName", "remosa")
            .set("OriginalFilename", "remosa.exe")
            .set("CompanyName", "Remosa")
            .set(
                "LegalCopyright",
                "Based on Beckon, Copyright (c) 2026 Om Singh. MIT License.",
            );
        if let Err(error) = resource.compile() {
            let message =
                format!("could not add the icon and version information to remosa.exe: {error}");
            // A release must never go out without them, but a build on someone's own machine need not fail for it.
            if std::env::var_os("CI").is_some() {
                panic!("{message}");
            }
            println!("cargo:warning={message}");
        }
    }
}
