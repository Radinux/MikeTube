# The YouTube cookies of the web browser where the user is signed in, read with yt-dlp (which decrypts the
# Chromium ones). Prints {"source": "<browser>|<profile>", "cookies": {...}} or null. argv[1]: the source to try
# first (the one used last time); argv[2]: the yt-dlp program, imported from its zip when yt-dlp isn't installed as a
# module (the Flatpak bundles the self-contained one).
import glob, json, os, sys
try:
    from yt_dlp.cookies import extract_cookies_from_browser
except ImportError:
    sys.path.insert(0, sys.argv[2])
    from yt_dlp.cookies import extract_cookies_from_browser

home = os.path.expanduser("~")
def g(*patterns):
    out = []
    for p in patterns:
        out += glob.glob(os.path.join(home, p))
    return out

candidates = []
for f in g(".mozilla/firefox/*/cookies.sqlite", ".config/mozilla/firefox/*/cookies.sqlite", ".config/zen/*/cookies.sqlite", ".zen/*/cookies.sqlite",
           ".librewolf/*/cookies.sqlite", ".floorp/*/cookies.sqlite", ".waterfox/*/cookies.sqlite", ".var/app/*/.mozilla/firefox/*/cookies.sqlite",
           ".var/app/*/.zen/*/cookies.sqlite", ".var/app/*/config/zen/*/cookies.sqlite", ".var/app/*/.librewolf/*/cookies.sqlite"):
    candidates.append(("firefox", os.path.dirname(f), f))
chromium = {
    "chrome": ["google-chrome"], "chromium": ["chromium"], "brave": ["BraveSoftware/Brave-Browser"], "edge": ["microsoft-edge"],
    "vivaldi": ["vivaldi"], "opera": ["opera"],
}
for name, dirs in chromium.items():
    for d in dirs:
        for f in g(f".config/{d}/*/Cookies", f".config/{d}/*/Network/Cookies", f".var/app/*/config/{d}/*/Cookies", f".var/app/*/config/{d}/*/Network/Cookies"):
            profile = os.path.dirname(f)
            if profile.endswith("/Network"):
                profile = os.path.dirname(profile)
            candidates.append((name, profile, f))

wanted = sys.argv[1] if len(sys.argv) > 1 else ""
candidates.sort(key=lambda c: (f"{c[0]}|{c[1]}" != wanted, -os.path.getmtime(c[2])))
for name, profile, _ in candidates:
    try:
        jar = extract_cookies_from_browser(name, profile)
    except Exception:
        continue
    cookies = {c.name: c.value for c in jar if c.domain.endswith("youtube.com") and c.value}
    if "SAPISID" in cookies or "__Secure-3PAPISID" in cookies:
        print(json.dumps({"source": f"{name}|{profile}", "cookies": cookies}))
        sys.exit(0)
print("null")
