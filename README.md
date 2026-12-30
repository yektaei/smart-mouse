# Smart-Mouse

Use a phone and its pen as a mouse, drawing tablet, touchpad and keyboard for your laptop, tablet, TV or projector. Free, no account, no ads.

**Android:** download `Smart-Mouse.apk` from the **Releases** page and follow [android/README.md](android/README.md).

**State: beta.** Known problem: over Bluetooth the pointer can stop for a moment and then catch up. Tried only on a Galaxy S25 Ultra with a Windows 11 laptop.
Report security problems privately, see [SECURITY.md](SECURITY.md).

There are two ways. **Bluetooth app** (Android, mouse and pen, nothing on the laptop): see [android/README.md](android/README.md).
**Browser** (any phone, also Screen mode): below. The laptop needs Python 3.10+ and nothing else.

## First use (Windows)

1. Double-click **Allow phone connection.bat** once and accept the Windows prompt.
   It opens one port (8765), for Smart-Mouse only, to devices on the same network only.
   If you also have another firewall (ESET, Kaspersky, Norton...), allow the same there: incoming, TCP, local port 8765, program `pythonw.exe`.
2. Double-click **Start Smart-Mouse.bat**.
3. Scan the QR code with the phone's camera.
4. The browser warns that the certificate is not known. This is expected: the laptop made it itself.
   Choose *Advanced*, then *Continue* (iPhone: *Show Details*, *visit this website*).
   To be sure it is your laptop, compare the certificate's SHA-256 with the line at the bottom of the window.
5. Choose **Allow** on the laptop. The phone is remembered for 30 days after its last use.

## Ways to connect

Pick one under **Connect through**. New links appear there within a few seconds.

| Link | What to do | Good for |
|---|---|---|
| USB cable | Phone: turn on *USB tethering* | Smoothest, most private |
| Wi-Fi | Both on the same network | Everyday use |
| Phone hotspot | Laptop joins the phone's hotspot | University or hotel Wi-Fi that keeps devices apart |
| Bluetooth | Pair the devices; phone: *Bluetooth tethering*; Windows: Bluetooth devices, *Join a personal area network* | Touchpad and Draw; Screen mode will be slow |

With tethering or a hotspot the laptop may use the phone's mobile data for internet. Turn mobile data off on the phone if you do not want this.
Each link has its own address, so the certificate warning and pairing appear once per link (again if the address changes).

## Modes

- **Touchpad**: slide, tap, two-finger scroll, two-finger tap for right-click, tap then hold to drag.
- **Draw**: the frame is the whole laptop screen. Pressure, tilt and hover are sent. Fingers are ignored once a pen is used.
- **Screen**: shows the laptop on the phone. Fingers act as a touch screen, the pen as a pen. **Zoom** enlarges the view on the phone only.

Only the laptop's main display is used.

## Safety

- All traffic is encrypted (HTTPS). Nothing goes through the internet or any company's server.
- A new phone needs the one-time code (5 minutes, 5 tries) *and* Allow on the laptop.
- Smart-Mouse listens only on the link you picked, and only while its window is open.
- Typing from the phone is off until you tick it.
- **Ctrl + Alt + F12** stops phone access at once. If the link drops, all buttons are released.
- Windows does not let Smart-Mouse press buttons in administrator windows or security prompts. Do not run it as administrator.
- A phone in control can do what you can do with the mouse. If you lose it, press **Forget phones**.

## Mac and Linux

Run `python3 app.py`. Pen, touchpad and keys are written but **have not been tested**; Screen mode is Windows only.
macOS: allow Python under *Privacy & Security, Accessibility*.
Linux: your user needs write access to `/dev/uinput`, and the package `python3-tk`.

## Tests

`py -3 tests/test_server.py` (security, no input is moved) and `py -3 tests/test_input_windows.py` (moves the pointer in a small window for some seconds).

## iPhone and the app stores

- `ios/`: the iPhone and iPad version (builds and passes its tests, never tried on a real iPhone, see its README)
- `store/`: texts, pictures and privacy policy for the stores

## Licence

MIT, see [LICENSE](LICENSE).
