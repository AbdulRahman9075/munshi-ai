# App setup

Run Git and Gradle commands from this `munshi-ai` folder. Restore the pinned
native dependency with:

```powershell
git submodule update --init --recursive
```

Install the Android SDK, NDK (Side by side), and CMake 3.22.1 through Android
Studio's SDK Manager. The desktop inference benchmark does not require the SDK;
see [tools/latency/README.md](tools/latency/README.md).

The standard assistant looks for `munshiai.gguf` in its own storage or in
`app/src/main/assets/slm`. Experimental v4 uses the separate filename
`munshiai-v4-d828c374.gguf`. Both files are ignored by Git: a fresh checkout
requires independently supplied model files before packaging for offline use.
In this workspace both verified models are already supplied. For v4, copy the
Desktop export into the asset directory before building:

```powershell
Copy-Item -LiteralPath "$env:USERPROFILE/Desktop/MunshiAI-v4-student1-Q4_K_M.gguf" -Destination 'app/src/main/assets/slm/munshiai-v4-d828c374.gguf'
```

The v4 model SHA-256 must be
`d828c374b3bcc261ee5f8d61607646b2fec719d4a2407c68f1ef3c7c33f66772`.
Supply the standard model separately under `munshiai.gguf`; do not rename the
v4 model to that filename because the two assistants use different contracts.
The standard legacy checkpoint in this workspace required full GGUF
reconversion with `--no-mtp`; its original export had inconsistent layer
metadata. See `context.md` for provenance and verification.

Each model adds approximately 529 MB to the package and is copied to app
storage on first use. Alternatively, put the correctly named model in the
app's external `files/slm` folder after installation. Never edit a model
through a hard link to its original export.

All new capabilities default off. Select **Settings → Experimental → New v4
model**, enable the desired capabilities, and **Save changes**. Turning off
the master switch selects the standard assistant. Existing preview and
confirmation controls still apply to writes.

