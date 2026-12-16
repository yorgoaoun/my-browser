import os, re, subprocess, time
PKG = "com.yorgo.browser"
os.makedirs("shots", exist_ok=True)
log = open("shots/results.txt", "w")

def adb(*a, out=False):
    r = subprocess.run(["adb", *a], capture_output=True)
    return r.stdout if out else r.stdout.decode(errors="replace")

def say(msg):
    print(msg, flush=True); log.write(msg + "\n"); log.flush()

def shot(name):
    open(f"shots/{name}.png", "wb").write(adb("exec-out", "screencap", "-p", out=True))

def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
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

adb("logcat", "-c")
say(adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk").strip())
adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"); time.sleep(8)
if any("isn't responding" in n for n in nodes()): tap("Wait")
shot("01-home"); check("home")
tap("Wikipedia", 15); shot("02-wikipedia"); check("browse shortcut")
tap("Home"); tap("YouTube", 25); shot("03-youtube"); check("youtube")
adb("shell", "input", "tap", "540", "900"); time.sleep(20); shot("03b-youtube-video"); check("youtube video")
tap("Home"); tap("Dailymotion", 25); shot("04-dailymotion"); check("dailymotion")
tap("Tabs"); shot("05-tabs-sheet"); tap("New tab"); check("new tab")
typeurl("speedtest.net", 25); shot("06-ad-heavy-site"); check("ad-heavy site")
tap("Menu"); shot("07-menu")
tap("Add this site to home"); check("add site")
tap("Menu"); tap("Search engine: DuckDuckGo"); shot("08-engines"); tap("Brave Search"); check("engine")
typeurl("ad blocking", 15); shot("09-search-brave"); check("search")
tap("Home"); swipe_up(); shot("10-home-scrolled"); check("home with saved site")
typeurl("www.w3schools.com/html/mov_bbb.mp4", 12); shot("11-video"); check("video page")
tap("Menu"); tap("Mini player", 4); adb("shell", "input", "keyevent", "3"); time.sleep(4)
shot("12-mini-player"); say("pip: " + ("yes" if "pip" in adb("shell", "dumpsys", "activity", "activities").lower() and PKG in adb("shell", "dumpsys", "window", "windows") else "unclear"))
adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"); time.sleep(5)
tap("Home"); shot("13-counter")
tap("Menu"); tap("Clear my data"); shot("14-confirm-clear"); tap("Clear everything"); check("clear data")
crash = adb("logcat", "-d", "-b", "crash").strip()
say("crashes: " + (crash[-3000:] if crash else "none"))
