# Smart-Mouse Bluetooth app (Android 9 or newer)

The phone becomes an ordinary Bluetooth mouse, keyboard and pressure pen. The laptop needs no network or firewall change, and no program unless you want the live screen.

## Install
1. Download `Smart-Mouse.apk` from the Releases page of this project, on the phone or copied by USB cable.
2. Open it on the phone in the Files app. Android asks to allow installing from this source: allow, install, then switch that permission off again.
   Play Protect may say it does not know the app, because it does not come from the Play Store. [SECURITY.md](../SECURITY.md) tells how to check that the file is genuine.

## Which phones
| Phone | What works |
|---|---|
| Android 9 or newer, any maker | Mouse, live screen; Pen with a finger or a simple pen |
| with an active pen (S Pen and similar) | also pressure, tilt, hover and side button |
| without a gyroscope | Motion only as Desk and Tilt |
| a maker that blocks Bluetooth mouse mode | the app says so; use the browser version (README.md in the folder above) |
| iPhone, iPad | not this app: use the browser version, or the untested iPhone app in `ios` |

Only used on a Galaxy S25 Ultra so far; other phones are checked by calculation, not by trying.

## Connect a laptop (once)
1. If the laptop already lists this phone under Bluetooth, remove it there first. Otherwise Windows keeps treating it as just a phone.
2. Open Smart-Mouse, allow *Nearby devices*, press **Let a new device find this phone**.
3. Laptop: Settings, Bluetooth & devices, Add device, Bluetooth, choose the phone.
4. Check that both show the same number, then accept on both.

Next time, just open the app: it reconnects to the last laptop.

## TVs, projectors, tablets and boxes
Any device that accepts a Bluetooth mouse or keyboard should work. If its Bluetooth is only for sound, it cannot.
1. On the first page tick **Simple mode for TVs and projectors** (mouse and keyboard only, in the plain form every device knows).
2. Pair: let the device find the phone, or pair it from the phone's Bluetooth settings, then choose it in the list (**Show all paired devices** if it is missing).
3. Useful keys: *Shortcuts*: TV home, TV back, volume, slides. *Keyboard*: arrows and Enter / OK.

Changing Simple mode later means: remove the phone on that device and pair again. For the laptop with pen, switch it off again.

## Live screen and window matching (Windows, optional)
Open `Start Screen View.bat` (folder above) on the laptop. It finds the phone by itself and sends the screen over Bluetooth. It needs Python 3.10+.
- **Laptop screen** in the app turns the picture on or off.
- **Area** (Pen) chooses what the board stands for: the whole screen, the active window (default), or an area you mark, such as the white page in Paint.
  An area you marked does not move with the window: mark it again after moving or resizing the window.

## Use
- **Pen**: pressure, tilt, hover, side button, eraser, Undo, Redo. `Blackboard.html` (folder above) is a board for the laptop.
- **Mouse**: finger mouse with Left, Right, Back, Forward, wheel and DPI steps.
  For games also switch off *Enhance pointer precision* in Windows (Mouse, Additional mouse settings, Pointer Options).
- **Motion**, four styles:
  - *Desk*: phone flat on the table, pushed like a normal mouse; lift it to put it back. Press **Calibrate** once for your table (about 20 seconds).
    Very slow movement is not felt by the sensors: slide a finger on the pad for that.
  - *Point*: aim at the laptop. *Hand*: turn or roll a relaxed wrist. *Tilt*: lean the phone, the pointer glides; go back to the starting position to stop.
  - Finger on the pad: tap = left click, hold = left button held, double-tap = right click. The button goes down the moment you touch, so a double-tap also sends one left click first: on links use the Right button or volume down. Settings can change this to pausing the pointer, or moving only while touching.
  - Middle button, **Hold to re-aim**: hold it, move the phone to a comfortable position, let go; the pointer waits and continues from there. A short tap keeps it paused until the next tap.
  - Volume up = left click (twice for a double-click), volume down = right click.
- **Keyboard**: what you type appears on the other device; corrections too. Set the layout button to the keyboard layout that the *other device* uses, or letters come out wrong. Motion is paused while typing.
- **Shortcuts**: copy, paste, undo, switch window, screenshot, language, volume, slides. They are the Windows ones.
- **Precision**: hold for slow movement, a short tap keeps it on. **Double-click**: one press. **Dim**: darkens the phone screen.
- *Settings*: left-handed layout, precision speed, and whether a double-tap in Motion is a right click or a double-click.
- **Auto-rotate / Vertical / Horizontal** is remembered for each mode; DPI for the finger mouse and for each motion style.
- *Settings*: steadiness of pen and mouse, speeds, vibration, link meter.
- If movement lags: run `Check delay.bat` (folder above) on the laptop. It times the reports from the phone and guides you through switching off what may disturb Bluetooth, one thing at a time.
  Also switch off *Enhance pointer precision* in Windows: it speeds the pointer up when reports arrive in bursts. The live screen waits while the pointer moves.

If Back, Forward, volume or media keys do nothing, remove the phone in the laptop's Bluetooth settings and add it again.

## Safety
- No internet permission: Android blocks the app from every network. Typed text is not stored, and the phone's keyboard is asked not to learn from it.
- Only laptops you tapped, or paired while the phone was made visible, can connect.
- The screen picture is accepted only from the laptop that is connected as mouse, goes only over Bluetooth, and only while Screen View is open on the laptop.
- Leaving the app or switching the screen off releases all buttons and disconnects.

## Build
`keymaps.py` writes `Layouts.java` from the keyboard layout files of Windows (reads only); add a line there for another layout.
`build.ps1` (PowerShell 7) uses the tools in `%USERPROFILE%\tools\android`. Keep `phonepen-signing.p12` and `phonepen-signing.txt` there private and backed up:
updates to an installed app need the same key.
