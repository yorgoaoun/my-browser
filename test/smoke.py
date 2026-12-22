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
    if not (alive and front):
        top = [l.strip() for l in adb("shell", "dumpsys", "activity", "activities").splitlines() if "ResumedActivity" in l][:2]
        say("   pid=" + (alive or "none") + " top=" + " | ".join(top))
        log_ = adb("logcat", "-d", "-b", "all", "-t", "3000")
        keep = [l for l in log_.splitlines() if re.search(r"yorgo|AndroidRuntime|DEBUG|lmkd|lowmemory|am_kill|am_proc_died|am_finish|Killing|died|FATAL|chromium", l)]
        say("   log:\n" + "\n".join(keep[-60:]))
        adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"); time.sleep(4)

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
shot("01-home"); time.sleep(6); shot("01b-home-icons"); check("home")
typeurl("adblock-tester.com", 40); shot("02-adblock-test"); check("ad block test page")
home(); shot("03-counter")
counter = [re.search(r'text="([0-9,]+)"', n) for n in nodes()]
say("blocked count: " + ", ".join(m.group(1) for m in counter if m))
menu(); shot("04-menu"); adb("shell", "input", "swipe", "540", "1300", "540", "2300", "250"); time.sleep(2); shot("05-menu-swiped-away"); check("swipe menu away")
menu(); tap("Settings"); shot("06-settings-with-back"); tap_prefix("Search engine"); shot("07-engines-with-back")
tap("Back"); shot("08-back-to-settings"); adb("shell", "input", "keyevent", "4"); time.sleep(2); shot("09-phone-back"); check("back buttons")
tap("Wikipedia", 15); tabs(); tap("New tab"); typeurl("example.com", 10)
tabs(); shot("10-tabs-icons")
adb("shell", "input", "swipe", "200", "2050", "1000", "2050", "250"); time.sleep(2); shot("11-tab-swiped"); check("swipe tab closed")
# --- new: private tab, address suggestions, small window, mini player ---
tabs(); tap("New private tab", 4); shot("12-private-home"); check("private tab")
bar(2)  # home
adb("shell", "input", "tap", "540", "2122"); time.sleep(1); adb("shell", "input", "text", "wiki"); time.sleep(4); shot("13-suggestions"); check("suggestions")
adb("shell", "input", "keyevent", "4"); time.sleep(1); adb("shell", "input", "keyevent", "4"); time.sleep(2)
adb("shell", "wm", "size", "1080x1100"); adb("shell", "wm", "density", "420"); time.sleep(4)
shot("14-small-window-home"); check("small window home")
adb("shell", "input", "tap", "540", "900"); time.sleep(2)
shot("15-small-window-after-tap"); check("small window tap")
adb("shell", "wm", "size", "reset"); adb("shell", "wm", "density", "reset"); time.sleep(4)
typeurl("https://www.w3schools.com/html/mov_bbb.mp4", 25); shot("16-video-page"); check("video page")
menu(); tap_any("Mini player", 6); shot("17-mini-player"); check("mini player")
adb("shell", "am", "start", "-n", f"{PKG}/.MainActivity"); time.sleep(5); shot("18-back-from-mini"); check("back from mini")
crash = adb("logcat", "-d", "-b", "crash").strip()
mine = "\n".join(l for l in crash.splitlines() if PKG in l or "FATAL" in l)
say("app crashes: " + (mine[-3000:] if mine else "none"))
