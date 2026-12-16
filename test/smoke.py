import os, re, subprocess, time
PKG = "com.yorgo.browser"
os.makedirs("shots", exist_ok=True)
log = open("shots/results.txt", "w")

def adb(*a, out=False):
    # Never let one stuck command (e.g. a UI dump while a video plays) hang the whole test.
    try:
        r = subprocess.run(["adb", *a], capture_output=True, timeout=45)
        data = r.stdout
    except subprocess.TimeoutExpired:
        print("TIMEOUT: adb " + " ".join(a), flush=True)
        data = b""
    return data if out else data.decode(errors="replace")

def say(msg):
    print(msg, flush=True); log.write(msg + "\n"); log.flush()

def shot(name):
    open(f"shots/{name}.png", "wb").write(adb("exec-out", "screencap", "-p", out=True))

def nodes():
    adb("shell", "rm", "-f", "/sdcard/ui.xml")
    adb("shell", "timeout", "30", "uiautomator", "dump", "/sdcard/ui.xml")
    return re.findall(r"<node [^>]*>", adb("shell", "cat", "/sdcard/ui.xml"))

def tap(value, wait=3):
    for n in nodes():
        if f'text="{value}"' in n or f'content-desc="{value}"' in n:
            x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups())
            adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
            time.sleep(wait); return True
    say(f"NOT FOUND: {value}"); return False

def check(step):
    alive = adb("shell", "pidof", PKG).strip()
    front = PKG in adb("shell", "dumpsys", "window", "displays")
    say(f"{step}: {'running' if alive and front else 'NOT RUNNING'}")

def typeurl(text, wait):
    tap("Search or type a site", 2)
    adb("shell", "input", "text", text)
    adb("shell", "input", "keyevent", "66"); time.sleep(wait)

def swipe_up():
    adb("shell", "input", "swipe", "540", "1700", "540", "700", "300"); time.sleep(2)

def tap_any(value, wait=3):
    """Tap, scrolling the sheet up once if the row is below the fold."""
    for n in nodes():
        if f'text="{value}"' in n or f'content-desc="{value}"' in n:
            return tap(value, wait)
    adb("shell", "input", "swipe", "540", "2000", "540", "1300", "300"); time.sleep(1)
    return tap(value, wait)

def tap_prefix(prefix, wait=3):
    for n in nodes():
        m = re.search(r'text="([^"]*)"', n)
        if m and m.group(1).startswith(prefix):
            return tap(m.group(1), wait)
    say(f"NOT FOUND: {prefix}..."); return False

adb("logcat", "-c")
say(adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk").strip())
adb("shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"); time.sleep(8)
if any("isn't responding" in n for n in nodes()): tap("Wait")
shot("01-home"); check("home")
tap("Wikipedia", 15); shot("02-wikipedia"); check("browse shortcut")
tap("Menu"); shot("03-menu"); tap("Reader mode", 5); shot("04-reader"); check("reader mode")
tap("Home"); tap("YouTube", 25); shot("05-youtube"); check("youtube")
adb("shell", "input", "tap", "540", "900"); time.sleep(20); shot("06-youtube-video"); check("youtube video")
tap("Tabs"); shot("07-tabs-sheet"); tap("New tab"); check("new tab")
typeurl("www.bbc.com/news", 25); shot("08-ad-heavy-site"); check("ad-heavy site")
tap("Menu"); tap("Add this site to home"); check("add site")
tap("Menu"); tap("More tools"); shot("09-more-tools"); tap("History"); shot("10-history"); check("history")
adb("shell", "input", "keyevent", "4"); time.sleep(2)
tap("Menu"); tap("Settings"); shot("11-settings"); tap_prefix("Search engine"); shot("12-engines"); tap("Brave Search"); check("engine")
typeurl("ad blocking", 15); shot("13-search-brave"); check("search")
tap("Home"); swipe_up(); shot("14-home-scrolled"); check("home with saved site")
typeurl("www.w3schools.com/html/mov_bbb.mp4", 12); shot("15-video"); check("video page")
tap("Menu"); tap("Settings"); tap_prefix("Playback speed"); shot("16-speed"); tap("1.5x"); check("speed")
tap("Menu"); tap("Mini player", 4); adb("shell", "input", "keyevent", "3"); time.sleep(4)
shot("17-mini-player"); say("pip window: " + ("yes" if "pinned" in adb("shell", "dumpsys", "activity", "activities").lower() else "check screenshot"))
adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"); time.sleep(5)
tap("Home"); shot("18-counter")
tap("Menu"); tap("Settings"); tap_any("Clear my data"); shot("19-confirm-clear"); tap("Clear everything"); check("clear data")
crash = adb("logcat", "-d", "-b", "crash").strip()
say("crashes: " + (crash[-3000:] if crash else "none"))
