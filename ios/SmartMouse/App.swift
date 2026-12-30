import SwiftUI

@main
struct SmartMouseApp: App {
    @StateObject private var model = Model()
    @Environment(\.scenePhase) private var phase
    var body: some Scene {
        WindowGroup { Root(model: model).preferredColorScheme(.dark).tint(Color(red: 0.49, green: 0.71, blue: 1)) }
            .onChange(of: phase) { p in model.front(p == .active) }
    }
}

struct Root: View {
    @ObservedObject var model: Model
    private var asking: Binding<Bool> { Binding(get: { if case .asking = model.state { return true }; return false }, set: { _ in }) }
    var body: some View {
        Group { if model.state == .connected { Mouse(model: model) } else { Connect(model: model) } }
            .alert("Use this iPhone as the mouse of the new device?", isPresented: asking, presenting: id) { id in
                Button("Allow") { model.hid.answer(id, true) }
                Button("Refuse", role: .cancel) { model.hid.answer(id, false) }
            } message: { _ in Text("Allow it only if you have just started pairing on your own computer, tablet or TV.") }
    }
    private var id: UUID? { if case .asking(let u) = model.state { return u }; return nil }
}

struct Connect: View {
    @ObservedObject var model: Model
    private var line: String {
        switch model.state {
        case .off: return "Turn on Bluetooth."
        case .denied: return "Smart-Mouse needs Bluetooth. Allow it in Settings, Smart-Mouse."
        case .unsupported(let why): return "The Bluetooth mouse did not start: \(why)"
        case .waiting: return "Ready. Waiting for a device\u{2026}"
        default: return "Starting\u{2026}"
        }
    }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text("Smart-Mouse").font(.largeTitle.bold())
                Text(line).font(.headline).foregroundColor(.accentColor)
                Text("Connect a computer, tablet or TV").font(.title3.bold())
                Text("1. Keep this page open.\n2. On the other device open the Bluetooth settings and add a new device.\n3. Choose Smart-Mouse. It may also appear under the name of this iPhone.\n4. Accept the pairing on both sides.")
                Text("Next time it reconnects when you open this app. If it does not, remove the phone in the Bluetooth settings of the other device and add it again.").foregroundColor(.secondary)
                if model.state == .denied, let u = URL(string: UIApplication.openSettingsURLString) { Link("Open Settings", destination: u) }
                Text("Everything stays between the two devices. The app has no account, no ads and sends nothing to the internet.").font(.footnote).foregroundColor(.secondary)
            }
            .frame(maxWidth: 560, alignment: .leading).padding(24)
        }
        .frame(maxWidth: .infinity)
    }
}

struct Mouse: View {
    @ObservedObject var model: Model
    @State private var settings = false
    @State private var typing = false
    @State private var keys = false

    private var hint: String {
        if model.mode == 0 { return "Slide to move, tap to click.\nTwo fingers scroll, two-finger tap is right-click.\nTap, then touch again and hold to drag." }
        if !model.aim.available { return "This device has no motion sensors. Use Mouse." }
        let s = ["", "Point: aim the phone at the screen like a pointer.", "Hand: hold the phone relaxed and turn or roll your wrist.", "Tilt: lean the phone and the pointer glides that way."][max(0, min(3, model.style))]
        return s + (model.finger == 0 ? "\nTouch here for left-click, hold to drag." : "\nTouch here to pause the pointer.")
    }

    var body: some View {
        VStack(spacing: 10) {
            HStack {
                Picker("Mode", selection: $model.mode) { Text("Mouse").tag(0); Text("Motion").tag(1) }.pickerStyle(.segmented)
                Button { typing.toggle() } label: { Image(systemName: "keyboard") }.accessibilityLabel("Keyboard").padding(8)
                Button { keys.toggle() } label: { Image(systemName: "command") }.accessibilityLabel("Shortcuts").padding(8)
                Button { settings = true } label: { Image(systemName: "gearshape") }.accessibilityLabel("Settings").padding(8)
            }
            if model.mode == 1 {
                Picker("Style", selection: $model.style) { Text("Point").tag(1); Text("Hand").tag(2); Text("Tilt").tag(3) }.pickerStyle(.segmented)
            }
            if typing { Typing(model: model) }
            if keys { Shortcuts(model: model) }
            ZStack {
                Pad(model: model)
                Text(hint).multilineTextAlignment(.center).font(.callout).foregroundColor(.secondary).padding().allowsHitTesting(false)
            }
            HStack(spacing: 10) {
                Press("Double-\nclick") { if $0 { model.doubleClick() } }
                Press("Precision") { model.precision($0) }
                if model.mode == 1 { Press("Hold to\nre-aim") { model.aim.pause($0) } }
                Press("Scroll \u{2191}") { if $0 { model.hid.act { $0.scroll(0, 1) } } }
                Press("Scroll \u{2193}") { if $0 { model.hid.act { $0.scroll(0, -1) } } }
            }.frame(height: 52)
            HStack(spacing: 10) {
                Press(model.lefty ? "Right" : "Left") { model.button(model.lefty ? 1 : 0, $0) }
                Press("Middle") { model.button(2, $0) }.frame(maxWidth: 90)
                Press(model.lefty ? "Left" : "Right") { model.button(model.lefty ? 0 : 1, $0) }
            }.frame(height: 84)
        }
        .padding(12)
        .background(Turn { model.aim.turned($0) })
        .persistentSystemOverlays(.hidden)
        .defersSystemGestures(on: .all)
        .sheet(isPresented: $settings) { Options(model: model) }
    }
}

/// Tells how the screen is turned.
struct Turn: UIViewRepresentable {
    let change: (UIInterfaceOrientation) -> Void
    init(_ c: @escaping (UIInterfaceOrientation) -> Void) { change = c }
    final class Watch: UIView {
        var change: (UIInterfaceOrientation) -> Void = { _ in }
        private var last = UIInterfaceOrientation.unknown
        override func layoutSubviews() { super.layoutSubviews(); look() }
        override func didMoveToWindow() {
            super.didMoveToWindow()
            NotificationCenter.default.removeObserver(self)
            if window != nil { NotificationCenter.default.addObserver(self, selector: #selector(later), name: UIDevice.orientationDidChangeNotification, object: nil) }
            look()
        }
        @objc private func later() { DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { [weak self] in self?.look() } }     // a half turn changes no size
        private func look() { if let o = window?.windowScene?.interfaceOrientation, o != last { last = o; change(o) } }
    }
    func makeUIView(context: Context) -> Watch { let w = Watch(); w.isUserInteractionEnabled = false; return w }
    func updateUIView(_ w: Watch, context: Context) { w.change = change }
}

struct Typing: View {
    @ObservedObject var model: Model
    @State private var line = ""
    @State private var missing = false
    @FocusState private var focus: Bool

    private func tap(_ k: UInt8) { model.key(0, k); if k != Reports.back { line = ""; model.typist.fresh() } }
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            TextField("Type here, it appears on the other device", text: $line)
                .textFieldStyle(.roundedBorder).focused($focus).submitLabel(.return)
                .onChange(of: line) { missing = model.type($0) }
                .onSubmit { model.key(0, Reports.enter); model.typist.fresh(); line = ""; focus = true }
            if missing { Text("One character has no key in the chosen layout.").font(.footnote).foregroundColor(.orange) }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack {
                    ForEach([("Enter", Reports.enter), ("\u{232B}", Reports.back), ("\u{2190}", 0x50), ("\u{2191}", 0x52), ("\u{2193}", 0x51), ("\u{2192}", 0x4F), ("Tab", Reports.tab), ("Esc", Reports.esc), ("Delete", 0x4C)] as [(String, UInt8)], id: \.0) { k in
                        Button(k.0) { tap(k.1) }.buttonStyle(.bordered)
                    }
                }
            }
        }
        .onAppear { model.typist.fresh(); focus = true }
    }
}

struct Shortcuts: View {
    @ObservedObject var model: Model
    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack {
                Group {
                    Button("Copy") { model.combo("c") }
                    Button("Paste") { model.combo("v") }
                    Button("Cut") { model.combo("x") }
                    Button("Undo") { model.combo("z") }
                    Button("Select all") { model.combo("a") }
                    Button("Save") { model.combo("s") }
                    Button("Switch window") { model.key(model.mac ? Reports.win : Reports.alt, Reports.tab) }
                }
                Group {
                    Button("Volume \u{2212}") { model.media(Reports.softer) }
                    Button("Volume +") { model.media(Reports.louder) }
                    Button("Mute") { model.media(Reports.mute) }
                    Button("Play / pause") { model.media(Reports.play) }
                    Button("Previous") { model.media(Reports.previous) }
                    Button("Next") { model.media(Reports.next) }
                }
                Group {
                    Button("Slide back") { model.key(0, 0x4B) }
                    Button("Slide on") { model.key(0, 0x4E) }
                    Button("Start show") { model.key(0, 0x3E) }
                    Button("TV home") { model.media(Reports.home) }
                    Button("TV back") { model.media(Reports.goBack) }
                }
            }.buttonStyle(.bordered)
        }
    }
}

struct Options: View {
    @ObservedObject var model: Model
    @Environment(\.dismiss) private var dismiss
    @State private var before = (0, 0)
    @State private var meter = ""
    private let clock = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    private func slide(_ t: String, _ v: Binding<Double>, _ r: ClosedRange<Double>) -> some View {
        VStack(alignment: .leading) { Text(t); Slider(value: v, in: r) { Text(t) } }
    }
    var body: some View {
        NavigationStack {
            Form {
                Section("Movement") {
                    slide("Mouse speed", $model.speed, 0.4...2.5)
                    slide("Motion speed", $model.aimSpeed, 0.3...2.5)
                    slide("Scroll speed", $model.scroll, 0.3...3)
                    slide("Direct to steady", $model.steady, 0...1)
                    slide("Precision button: slower to faster", $model.precise, 0.1...0.7)
                    Toggle("Speed up fast finger movements", isOn: $model.boost)
                }
                Section("Buttons") {
                    Picker("Motion: a finger on the pad", selection: $model.finger) { Text("is the mouse button").tag(0); Text("pauses the pointer").tag(1) }
                    Toggle("Motion: second quick tap is a right click", isOn: $model.tapRight)
                    Toggle("Left-handed layout", isOn: $model.lefty)
                    Toggle("Vibrate on clicks (not in Motion)", isOn: $model.buzz)
                }
                Section("Other device") {
                    Picker("Keyboard layout set there", selection: $model.layout) { ForEach(Typist.layouts.indices, id: \.self) { Text(Typist.layouts[$0].name).tag($0) } }
                    Toggle("It is a Mac or iPad (use the Command key)", isOn: $model.mac)
                    Picker("Bluetooth pace", selection: $model.pace) { Text("Fastest").tag(0); Text("Medium").tag(1); Text("Calm").tag(2) }
                    Text(meter).font(.footnote).foregroundColor(.secondary)
                    Button("Forget all devices", role: .destructive) { model.hid.forgetAll(); dismiss() }
                }
            }
            .navigationTitle("Settings")
            .toolbar { Button("Done") { dismiss() } }
            .onReceive(clock) { _ in
                let n = (model.hid.sent, model.hid.refused)
                meter = "\(n.0 - before.0) reports in the last second, \(n.1 - before.1) waits"
                before = n
            }
        }
    }
}
