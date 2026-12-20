#!/bin/sh
# Installs MikeTune for Linux (Rust) for the current user: the program, its own yt-dlp, the menu entry.
#   cd linux && ./install.sh
set -e
cd "$(dirname "$0")"
DATA="${XDG_DATA_HOME:-$HOME/.local/share}"
APP="$DATA/miketune-rs"

cargo build --release -p miketune
mkdir -p "$APP/bin" "$DATA/applications" "$DATA/icons/hicolor/512x512/apps"
install -m 755 target/release/miketune "$APP/bin/miketune"

# yt-dlp gives the stream addresses: a private copy, updated at each install
if [ ! -x "$APP/yt-dlp/bin/yt-dlp" ]; then
    python3 -m venv "$APP/yt-dlp"
fi
"$APP/yt-dlp/bin/pip" install -q --upgrade "yt-dlp[default]"

install -m 644 app/assets/miketune.png "$DATA/icons/hicolor/512x512/apps/app.mikeneko.MikeTune.png"
cat > "$DATA/applications/app.mikeneko.MikeTune.desktop" <<DESKTOP
[Desktop Entry]
Type=Application
Name=MikeTune
Comment=Music from YouTube Music
Exec=$APP/bin/miketune
Icon=app.mikeneko.MikeTune
Categories=Audio;Music;Player;AudioVideo;
StartupWMClass=app.mikeneko.MikeTune
Terminal=false
DESKTOP
# The Compose prototype's entries (and the first Rust install's), replaced by this one
rm -f "$DATA/applications/miketune.desktop" "$DATA/applications/miketune-vulkan.desktop" "$DATA/icons/hicolor/512x512/apps/miketune.png"
update-desktop-database "$DATA/applications" 2>/dev/null || true
echo "MikeTune installed: $APP/bin/miketune"
