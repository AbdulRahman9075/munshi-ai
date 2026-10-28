# App setup

Run Git and Gradle commands from this `munshi-ai` folder. Restore the pinned
native dependency with:

```powershell
git submodule update --init --recursive
```

Install the Android SDK, NDK (Side by side), and CMake 3.22.1 through Android
Studio's SDK Manager. The desktop inference benchmark does not require the SDK;
see [tools/latency/README.md](tools/latency/README.md).

The app looks for `munshiai.gguf` in its own storage or in `assets/slm`. In this
workspace the supplied model is already linked at the expected asset path. If
the asset is missing in another checkout, run from `munshi-ai`:

```powershell
if (-not (Test-Path 'app/src/main/assets/slm/munshiai.gguf')) {
    Copy-Item -LiteralPath '../model 4 bit quantized/qwen_student_101-q4_k_m.gguf' -Destination 'app/src/main/assets/slm/munshiai.gguf'
}
```

The GGUF is ignored by Git. Bundling it adds approximately 529 MB to the app
package; on first load the app copies it into app storage for inference. An
alternative is to place the same file, named `munshiai.gguf`, in the app's
external `files/slm` folder after installation.

The existing workspace asset is a hard link to the supplied model, so it does
not create a second local data copy. Writing to either path changes the same
file; make an independent copy before modifying model bytes.

