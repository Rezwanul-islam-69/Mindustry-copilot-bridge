# Mindustry Copilot companion

The Android game build does not embed the Copilot runtime. This companion runs
the official Java SDK in a Linux ARM64 glibc environment, such as Ubuntu in
Termux `proot-distro`, and listens only on `127.0.0.1:8765`.

The service prints a random local access token at startup. Paste that token
into the AI Controller dialog in the game. The token grants access to the
local companion; it is not a GitHub credential. The Copilot SDK performs
GitHub device sign-in in the companion, and GitHub credentials stay outside
the game APK.

The game sends a compact state snapshot and the player's prompt to Copilot.
The companion has no available tools and accepts only a JSON plan containing
up to three `build` actions. The game independently checks single-player mode,
block unlocks, placement validity, and core inventory before queueing each
build. Prompts and state are sent to the user's Copilot account; don't include
private information in prompts.

## Run on Termux

Install `proot-distro`, create an Ubuntu container, and install JDK 17 inside
it. From the repository directory, run the companion using the repository's
Gradle wrapper in that container:

```sh
pkg install proot-distro
proot-distro install ubuntu
proot-distro login ubuntu -- apt update
proot-distro login ubuntu -- apt install -y openjdk-17-jdk
proot-distro login -b "$HOME/Mindustry-copilot-bridge:/workspace/Mindustry-copilot-bridge" ubuntu -- bash -lc \
  'cd /workspace/Mindustry-copilot-bridge && ./gradlew -p companion run'
```

In the game, set the companion address to `127.0.0.1:8765`, paste the printed
token, then use **Check companion** and **Connect GitHub account**. The device
sign-in code opens in the browser; approve it and use **Check sign-in**.

Build and test the service with:

```sh
./gradlew -p companion test
```

The companion stores its access token and selected account ID under
`~/.config/mindustry-copilot-bridge/` in the Linux container with owner-only
permissions. The game token field is intentionally session-only and is not
written into Mindustry settings. It never binds to a LAN address.
