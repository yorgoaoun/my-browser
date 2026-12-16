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

# App controls are tapped by position (Pixel 6, 1080x2400) so a website's own "Home" or "Menu" link can't be hit by mistake.
BAR_Y, PILL_Y = 2262, 2122
def bar(i, wait=3):  # 0 back, 1 forward, 2 home, 3 tabs, 4 menu
    adb("shell", "input", "tap", str(108 + 216 * i), str(BAR_Y)); time.sleep(wait)
def home(): bar(2)
def menu(): bar(4)
def tabs(): bar(3)

def typeurl(text, wait):
    adb("shell", "input", "tap", "540", str(PILL_Y)); time.sleep(2)
    adb("shell", "input", "keyevent", "KEYCODE_MOVE_END")
    adb("shell", "input", "keyevent", "--longpress", "KEYCODE_DEL")
    for _ in range(3): adb("shell", "input", "keyevent", "KEYCODE_CTRL_LEFT")
    adb("shell", "input", "text", text.replace(" ", "%s"))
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
menu(); shot("03-menu"); tap("Reader mode", 5); shot("04-reader"); check("reader mode")
home(); typeurl("m.youtube.com/watch?v=aqz-KE-bpKQ", 30); shot("05-youtube-video"); check("youtube video")
adb("shell", "input", "tap", "540", "500"); time.sleep(15); shot("06-youtube-playing"); check("youtube playing")
tabs(); shot("07-tabs-sheet"); tap("New tab"); check("new tab")
typeurl("www.bbc.com/news", 25); shot("08-news-site"); check("news site")
menu(); tap("Add this site to home"); check("add site")
menu(); tap("More tools"); shot("09-more-tools"); tap("History"); shot("10-history"); check("history")
adb("shell", "input", "keyevent", "4"); time.sleep(2)
menu(); tap("Settings"); shot("11-settings"); tap_prefix("Search engine"); shot("12-engines"); tap("Brave Search"); check("engine")
home(); typeurl("ad blocking", 15); shot("13-search-brave"); check("search")
home(); swipe_up(); shot("14-home-scrolled"); check("home with saved site")
home(); typeurl("www.w3schools.com/html/mov_bbb.mp4", 12); shot("15-video"); check("video page")
menu(); tap("Settings"); tap_prefix("Playback speed"); shot("16-speed"); tap("1.5x"); check("speed")
menu(); tap("Mini player", 4); adb("shell", "input", "keyevent", "3"); time.sleep(4)
shot("17-mini-player"); say("pip window: " + ("yes" if "pinned" in adb("shell", "dumpsys", "activity", "activities").lower() else "check screenshot"))
adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"); time.sleep(5)
home(); shot("18-counter")
counter = [re.search(r'text="([0-9,]+)"', n) for n in nodes()]
say("blocked count: " + ", ".join(m.group(1) for m in counter if m))
menu(); tap("Settings"); tap_any("Clear my data"); shot("19-confirm-clear"); tap("Clear everything"); check("clear data")
crash = adb("logcat", "-d", "-b", "crash").strip()
mine = "\n".join(l for l in crash.splitlines() if PKG in l or "FATAL" in l)
say("app crashes: " + (mine[-3000:] if mine else "none"))
