#!/usr/bin/env python3
"""Build the 24-second Qwen worker against the pinned QAIRT SDK(s)."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import zipfile
from model_lock import load_model_lock

source = Path(__file__).resolve().parent
cache = Path.home() / ".cache/codex"
default_sdk = Path(os.environ.get("QAIRT_SDK_ROOT", cache / "dependencies/qairt/2.50.0/sdk/qairt/2.50.0.260828"))

REQUIRED_MODEL_FILES = [
    "audio_cnn.bin",
    "audio_window.bin",
    "decoder.bin",
    "embedding-scales.f32",
    "embedding.int8",
    "mel_filters.f32",
    "prompt_auto_prefix.i32",
    "prompt_auto_suffix.i32",
    "prompt_en_prefix.i32",
    "prompt_en_suffix.i32",
    "prompt_ja_prefix.i32",
    "prompt_ja_suffix.i32",
    "prompt_pt_prefix.i32",
    "prompt_pt_suffix.i32",
    "prompt_zh_prefix.i32",
    "prompt_zh_suffix.i32",
    "token_bytes.bin",
    "token_offsets.i32",
]


def verify_sha256(path: Path, expected: str, label: str) -> int:
    if not path.is_file():
        raise SystemExit(f"Missing QAIRT file for {label}: {path}")
    with path.open("rb") as stream:
        actual = hashlib.file_digest(stream, "sha256").hexdigest()
    if actual != expected:
        raise SystemExit(f"Unexpected QAIRT checksum for {label}: {path}")
    return path.stat().st_size


def resolve_sdk_root(sdk_spec: dict) -> Path:
    env_var = sdk_spec.get("envVar")
    if env_var and os.environ.get(env_var):
        return Path(os.environ[env_var])
    fallback_env = sdk_spec.get("fallbackEnvVar")
    if fallback_env and os.environ.get(fallback_env):
        return Path(os.environ[fallback_env])
    return cache / sdk_spec["defaultCachePath"]


def resolve_ndk_compiler(ndk_root: Path | None) -> Path:
    candidates: list[Path] = []
    if ndk_root is not None:
        candidates.append(ndk_root)
    if os.environ.get("ANDROID_NDK_ROOT"):
        candidates.append(Path(os.environ["ANDROID_NDK_ROOT"]))
    android = Path(os.environ.get("ANDROID_HOME") or Path.home() / "Library/Android/sdk")
    candidates.append(android / "ndk/28.2.13676358")
    ndk_dir = android / "ndk"
    if ndk_dir.is_dir():
        candidates.extend(sorted((p for p in ndk_dir.iterdir() if p.is_dir()), reverse=True))
    for candidate in candidates:
        prebuilt = candidate / "toolchains/llvm/prebuilt"
        if prebuilt.is_dir():
            compiler = next(prebuilt.glob("*/bin/aarch64-linux-android26-clang++"), None)
            if compiler is not None:
                return compiler
    raise SystemExit("Could not find aarch64-linux-android26-clang++ in Android NDK")


def compile_worker(jni_root: Path, header_sdk: Path, ndk_root: Path | None) -> None:
    compiler = resolve_ndk_compiler(ndk_root)
    jni = jni_root / "arm64-v8a"
    jni.mkdir(parents=True, exist_ok=True)
    subprocess.run([
        compiler, "-O3", "-std=c++20", "-Wall", "-Wextra", "-static-libstdc++", "-s",
        "-I", header_sdk / "include/QNN", source / "main.cc", "-ldl",
        "-o", jni / "libandroid_ai_qwen_htp.so",
    ], check=True)


def build_multi(jni: Path, assets: Path, lock: dict, profile: str, ndk_root: Path | None) -> None:
    sdks = lock["sdks"]
    header_sdk = resolve_sdk_root(sdks["2.50.0.260828"])
    compile_worker(jni, header_sdk, ndk_root)

    assets.mkdir(parents=True, exist_ok=True)
    packaged_zip_paths = set()
    runtimes_manifest = {}

    with zipfile.ZipFile(assets / "qwen-htp-runtime.zip", "w", zipfile.ZIP_DEFLATED) as archive:
        for version, sdk_spec in sorted(sdks.items()):
            sdk_root = resolve_sdk_root(sdk_spec)
            short_ver = ".".join(version.split(".")[:2])
            notices = assets / f"licenses/qualcomm-qairt-{short_ver}"
            notices.mkdir(parents=True, exist_ok=True)
            for name, expected in sorted(sdk_spec["notices"].items()):
                path = sdk_root / name
                verify_sha256(path, expected, f"{version}/{name}")
                shutil.copyfile(path, notices / name)

        for runtime_key, runtime_spec in sorted(lock["runtimes"].items()):
            version = runtime_spec["qairtVersion"]
            sdk_spec = sdks[version]
            sdk_root = resolve_sdk_root(sdk_spec)
            combined = {}
            combined.update(sdk_spec["commonLibraries"])
            combined.update(runtime_spec["libraries"])
            runtime_libs = {}
            for lib_name, item in sorted(combined.items()):
                path = sdk_root / item["sdkPath"] if "sdkPath" in item else cache / item["cachePath"]
                size = verify_sha256(path, item["sha256"], f"{runtime_key}/{lib_name}")
                zip_path = f"{version}/{lib_name}"
                if zip_path not in packaged_zip_paths:
                    archive.write(path, zip_path)
                    packaged_zip_paths.add(zip_path)
                runtime_libs[lib_name] = {
                    "zipPath": zip_path,
                    "bytes": size,
                    "sha256": item["sha256"],
                }
            runtimes_manifest[runtime_key] = {
                "qairtVersion": version,
                "hexagon": runtime_spec["hexagon"],
                "htpArch": runtime_spec["htpArch"],
                "socModels": runtime_spec["socModels"],
                "libraries": runtime_libs,
            }

    manifest = {
        "schemaVersion": 2,
        "profile": profile,
        "runtimes": runtimes_manifest,
        "requiredModelFiles": REQUIRED_MODEL_FILES,
    }
    (assets / "qwen-htp-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")


def build_legacy(jni: Path, assets: Path, model_lock: Path, profile: str, lock: dict, ndk_root: Path | None) -> None:
    runtime = lock["libraries"]
    qwen = load_model_lock(model_lock, profile)
    models = qwen["models"]
    compile_worker(jni, default_sdk, ndk_root)

    assets.mkdir(parents=True, exist_ok=True)
    libraries = {}
    with zipfile.ZipFile(assets / "qwen-htp-runtime.zip", "w", zipfile.ZIP_DEFLATED) as archive:
        for name, item in sorted(runtime.items()):
            path = default_sdk / item["sdkPath"] if "sdkPath" in item else cache / item["cachePath"]
            libraries[name] = verify_sha256(path, item["sha256"], name)
            archive.write(path, name)

    notices = assets / "licenses/qualcomm-qairt-2.50"
    notices.mkdir(parents=True, exist_ok=True)
    for name, expected in lock["notices"].items():
        path = default_sdk / name
        verify_sha256(path, expected, name)
        shutil.copyfile(path, notices / name)
    manifest = {
        "socModels": qwen["socModels"],
        "profile": profile,
        "models": {name: size for name, (size, _) in models.items()},
        "libraries": libraries,
    }
    if "htpArch" in qwen:
        manifest["htpArch"] = qwen["htpArch"]
    (assets / "qwen-htp-manifest.json").write_text(json.dumps(manifest) + "\n")


def build(jni: Path, assets: Path, model_lock: Path, profile: str, runtime_lock: Path, ndk_root: Path | None = None) -> None:
    lock = json.loads(runtime_lock.read_text())
    if "sdks" in lock and "runtimes" in lock:
        build_multi(jni, assets, lock, profile, ndk_root)
    else:
        build_legacy(jni, assets, model_lock, profile, lock, ndk_root)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jni", type=Path, required=True)
    parser.add_argument("--assets", type=Path, required=True)
    parser.add_argument("--ndk", type=Path, default=None)
    parser.add_argument("--model-lock", type=Path, default=source / "models.json")
    parser.add_argument("--runtime-lock", type=Path, default=source / "libraries.json")
    parser.add_argument("--profile", default="multi")
    args = parser.parse_args()
    build(args.jni, args.assets, args.model_lock, args.profile, args.runtime_lock, args.ndk)
