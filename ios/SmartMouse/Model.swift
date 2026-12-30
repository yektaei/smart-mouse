import Combine
import SwiftUI

/// Settings, the link and the sensors.
@MainActor
final class Model: ObservableObject {
    let hid = HidPeripheral()
    let aim: AimSensor
    @Published var state = HidPeripheral.State.starting

    @AppStorage("mode") var mode = 0                // 0 mouse, 1 motion
    @AppStorage("style") var style = 1              // Motion.Style
    @AppStorage("finger") var finger = 0            // Motion: 0 the finger is the mouse button, 1 it pauses the pointer
    @AppStorage("speed") var speed = 1.0
    @AppStorage("aim") var aimSpeed = 1.0
    @AppStorage("scroll") var scroll = 1.0
    @AppStorage("steady") var steady = 0.5
    @AppStorage("precise") var precise = 0.3
    @AppStorage("boost") var boost = false
    @AppStorage("tapRight") var tapRight = true
    @AppStorage("lefty") var lefty = false
    @AppStorage("buzz") var buzz = true
    @AppStorage("mac") var mac = false              // shortcuts use the Command key
    @AppStorage("pace") var pace = 1
    @AppStorage("layout") var layout = -1

    private(set) var typist = Typist(nil)
    private var typistFor = -2, watch: AnyCancellable?, inFront = false
    private let tick = UIImpactFeedbackGenerator(style: .light)

    init() {
        aim = AimSensor(hid)
        hid.onState = { [weak self] s in self?.state = s; self?.apply() }
        watch = objectWillChange.receive(on: DispatchQueue.main).sink { [weak self] _ in self?.apply() }
        if layout < 0 {
            let here = Locale.preferredLanguages.first ?? "en", all = Typist.layouts
            layout = all.firstIndex { $0.lang == here } ?? all.firstIndex { !$0.lang.isEmpty && $0.lang == here.prefix(2) } ?? 0
        }
    }

    func front(_ on: Bool) {
        inFront = on
        if on { hid.start() }
        hid.run(on)
        apply()
    }

    /// Brings link and sensors in line with the settings. Changes no setting itself.
    private func apply() {
        aim.set(Motion.Style(rawValue: style) ?? .point, steady: steady, gain: 30 * aimSpeed)
        let on = inFront && state == .connected
        aim.run(on && mode == 1)
        UIApplication.shared.isIdleTimerDisabled = on
        let b = [0.008, 0.011, 0.016][max(0, min(2, pace))]
        let h = hid
        h.queue.async { h.beat = b }
        if typistFor != layout {
            typistFor = layout
            typist = Typist(Typist.layouts.indices.contains(layout) ? Typist.layouts[layout] : Typist.layouts.first)
        }
    }

    func button(_ n: Int, _ down: Bool) {
        if mode == 1 { aim.click() } else if down && buzz { tick.impactOccurred() }     // never in Motion: it would shake the pointer
        hid.act { $0.button(n, down) }
    }

    func doubleClick() { hid.act { o in for d in [true, false, true, false] { o.button(0, d) } } }
    func precision(_ on: Bool) { let k = on ? precise : 1, h = hid; h.queue.async { h.out.scale = k } }
    func key(_ mods: UInt8, _ k: UInt8) { hid.act { $0.key(mods, k) } }
    func media(_ bit: UInt8) { hid.act { $0.media(bit) } }
    func combo(_ letter: Character) { typist.combo(mac ? Reports.win : Reports.ctrl, letter) { m, k in key(m, k) } }
    func type(_ line: String) -> Bool { typist.update(line) { m, k in key(m, k) } }
}
