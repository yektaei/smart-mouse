# Smart-Mouse for iPhone and iPad

A Bluetooth LE mouse and keyboard, iOS 16 or newer. Nothing to install on the other device.

**State, 30 December 2026: it builds and its tests pass on GitHub's Mac, but it has never been tried on a real iPhone.** Whether pairing works is not known yet.

Has: Mouse, Motion (Point, Hand, Tilt), keyboard with 21 layouts, shortcuts, media keys. Not yet: Desk, the drawing pen with pressure, the laptop screen.

- Build on a Mac: `brew install xcodegen && xcodegen && open SmartMouse.xcodeproj`
- Build without a Mac: GitHub builds and tests it with `.github/workflows/ios.yml` (main folder) at every change of this folder.
- Set your own app ID in `project.yml`.
- `SmartMouse/Core` holds the same motion, click and typing code as the Android app. `Tests` compares it with results of the Android code (`android/test/Golden.java`).

How it works: iOS refuses the HID service under its short number 1812 but accepts it written out in full. The advertisement uses the short number. All reports need an encrypted link, which starts the pairing. Apple does not officially support this, so check it after every new iOS version.

Nothing is sent to a new device before you allow it. The app works only while it is open; it lets go of all keys when it is left.
