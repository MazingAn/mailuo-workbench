use std::{env, path::PathBuf, process::Command};

fn main() {
    for input in [
        "../agent/contract-intake.mjs",
        "../agent/workstation-turns.mjs",
        "../agent/contract-dialogue.mjs",
        "../agent/contract-follow-up-actions.mjs",
        "../agent/model-bridge.mjs",
        "../agent/contract-tools.mjs",
        "../agent/contract-tools.mjs",
        "../agent/model-bridge.mjs",
        "../agent/build-contract-intake.mjs",
        "../agent/package-lock.json",
        "../agent/vendor/deepseek-harness/packages",
        "../agent/vendor/deepseek-harness/tsconfig.base.json",
        "../agent/vendor/deepseek-harness/vendor/cordis/src",
        "../agent/vendor/deepseek-harness/vendor/cosmokit/src",
        "../agent/vendor/deepseek-harness/vendor/schemastery/src",
        "../package-lock.json",
    ] {
        println!("cargo:rerun-if-changed={input}");
    }
    let target = PathBuf::from(env::var_os("OUT_DIR").expect("Missing Rust build directory"));
    let status = Command::new("node")
        .arg("../agent/build-contract-intake.mjs")
        .arg(target.join("contract-intake-harness.mjs"))
        .status()
        .expect("Building the contract Harness requires Node 24");
    assert!(
        status.success(),
        "Contract Harness build failed. Install the agent dependencies with npm --prefix agent ci"
    );
    tauri_build::build();
}
