import SwiftUI
import UIKit

/// The touch area. Mouse: slide, tap, two fingers scroll. Motion: the finger is the mouse button, or pauses the pointer.
final class PadView: UIView {
    enum Use { case slide, buttons, pause }
    var use = Use.slide { didSet { if use != oldValue { reset() } } }
    var gain = 2.0, scroll = 1.0, boost = false
    var onMove: (Double, Double) -> Void = { _, _ in }
    var onScroll: (Double, Double) -> Void = { _, _ in }
    var onButton: (Int, Bool) -> Void = { _, _ in }
    var onPause: (Bool) -> Void = { _ in }
    private(set) lazy var taps = Taps { [weak self] n, d in self?.onButton(n, d) }

    private let smooth = Smooth(9, 0.06)
    private var fingers: [UITouch] = [], most = 0, held = false, moving = false
    private var start = 0.0, tapped = 0.0, moved = 0.0, travel = 0.0
    private var sx = 0.0, sy = 0.0, vx = 0.0, vy = 0.0
    private var link: CADisplayLink?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        backgroundColor = UIColor(white: 0.13, alpha: 1)
        layer.cornerRadius = 18
        isAccessibilityElement = true
        accessibilityLabel = "Mouse area"
        accessibilityTraits = .allowsDirectInteraction
    }
    required init?(coder: NSCoder) { fatalError() }

    func steady(_ s: Double) { let k = pow(4, 0.5 - s); smooth.calm = 6 * k; smooth.eager = 0.05 * k }

    func reset() {
        if held { onButton(0, false) }
        held = false
        fingers = []
        taps.cancel()
        onPause(false)
        stopGlide()
    }

    private func centre(_ ts: [UITouch]) -> (Double, Double) {
        var x = 0.0, y = 0.0
        for t in ts { let p = t.preciseLocation(in: self); x += Double(p.x); y += Double(p.y) }
        let n = Double(max(1, ts.count))
        return (x / n, y / n)
    }

    /// Start measuring from here, so adding or lifting a finger never makes the pointer jump.
    private func rest() { let (x, y) = centre(fingers); smooth.reset(); smooth.add(x, y, 0); sx = x; sy = y }

    private func step(_ x: Double, _ y: Double, _ now: Double) {
        let dt = max(0.001, now - moved)
        moved = now
        smooth.add(x, y, dt)
        let dx = smooth.x - sx, dy = smooth.y - sy
        travel += hypot(dx, dy)
        if !moving && travel < 1.5 && now - start < 0.12 { return }     // a tap wobbles a little; nothing is lost, it is sent later
        moving = true
        sx = smooth.x; sy = smooth.y
        if most == 1 {
            let g = gain * (boost ? min(2.5, 0.8 + hypot(dx, dy) / dt / 700) : 1)
            onMove(dx * g, dy * g)
        } else if fingers.count == 2 {
            let k = scroll / 20
            onScroll(-dx * k, dy * k)
            vx = 0.7 * vx - 0.3 * dx * k / dt
            vy = 0.7 * vy + 0.3 * dy * k / dt
        }
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        let now = touches.first?.timestamp ?? 0, first = fingers.isEmpty
        fingers.append(contentsOf: touches)
        if use == .pause { if first { onPause(true) }; return }
        if use == .buttons { if first { taps.down(now) }; return }
        if first {
            stopGlide()
            start = now; moved = now
            travel = 0; vx = 0; vy = 0
            moving = false
            most = 0
            if now - tapped < 0.25 { held = true; onButton(0, true) }
        }
        most = max(most, fingers.count)
        rest()
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard use == .slide else { return }
        if fingers.count == 1, let t = fingers.first, let all = event?.coalescedTouches(for: t), !all.isEmpty {
            for c in all { let (x, y) = centre([c]); step(x, y, c.timestamp) }          // every sample the screen has, not only one per picture
        } else { let (x, y) = centre(fingers); step(x, y, touches.first?.timestamp ?? moved) }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        let now = touches.first?.timestamp ?? 0
        fingers.removeAll { touches.contains($0) }
        if use == .pause { if fingers.isEmpty { onPause(false) }; return }
        if use == .buttons { if fingers.isEmpty { taps.up(now) }; return }
        if !fingers.isEmpty { rest(); return }
        if held { held = false; onButton(0, false); tapped = 0 }
        else if now - start < 0.22 && travel < 8 {
            let b = min(most, 3) - 1
            onButton(b, true)
            onButton(b, false)
            tapped = b == 0 ? now : 0
        } else if most == 2 && now - moved < 0.06 { glide() }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) { reset() }

    // scrolling runs out gently
    private func glide() {
        stopGlide()
        moved = CACurrentMediaTime()
        let l = CADisplayLink(target: self, selector: #selector(tick))
        l.add(to: .main, forMode: .common)
        link = l
    }
    private func stopGlide() { link?.invalidate(); link = nil }
    @objc private func tick() {
        let now = CACurrentMediaTime(), dt = min(0.04, now - moved), f = exp(-dt / 0.28)
        moved = now
        vx *= f; vy *= f
        if hypot(vx, vy) < 1.5 { stopGlide(); return }
        onScroll(vx * dt, vy * dt)
    }
}

struct Pad: UIViewRepresentable {
    @ObservedObject var model: Model
    func makeUIView(context: Context) -> PadView {
        let v = PadView()
        let m = model
        v.onMove = { x, y in m.hid.act { $0.move(x, y) } }
        v.onScroll = { x, y in m.hid.act { $0.scroll(x, y) } }
        v.onButton = { n, d in m.button(n, d) }
        v.onPause = { m.aim.pause($0) }
        return v
    }
    func updateUIView(_ v: PadView, context: Context) {
        v.use = model.mode == 0 ? .slide : model.finger == 0 ? .buttons : .pause
        v.gain = 2 * model.speed
        v.scroll = model.scroll
        v.boost = model.boost
        v.taps.right = model.tapRight
        v.steady(model.steady)
    }
    static func dismantleUIView(_ v: PadView, coordinator: ()) { v.reset() }
}

/// A key that reacts the moment it is touched and stays down as long as the finger does.
struct Press: UIViewRepresentable {
    let title: String, change: (Bool) -> Void
    init(_ title: String, _ change: @escaping (Bool) -> Void) { self.title = title; self.change = change }

    final class Key: UILabel {
        var change: (Bool) -> Void = { _ in }
        private var down = false
        func set(_ d: Bool) { if d != down { down = d; backgroundColor = Key.colour(d); change(d) } }
        static func colour(_ d: Bool) -> UIColor { d ? .systemBlue : UIColor(white: 0.22, alpha: 1) }
        override func touchesBegan(_ t: Set<UITouch>, with e: UIEvent?) { set(true) }
        override func touchesEnded(_ t: Set<UITouch>, with e: UIEvent?) { set(false) }
        override func touchesCancelled(_ t: Set<UITouch>, with e: UIEvent?) { set(false) }
        override func accessibilityActivate() -> Bool { set(true); set(false); return true }
    }
    func makeUIView(context: Context) -> Key {
        let k = Key()
        k.isUserInteractionEnabled = true
        k.textAlignment = .center
        k.numberOfLines = 2
        k.textColor = .white
        k.font = .preferredFont(forTextStyle: .body)
        k.adjustsFontSizeToFitWidth = true
        k.backgroundColor = Key.colour(false)
        k.layer.cornerRadius = 14
        k.clipsToBounds = true
        k.accessibilityTraits = .button
        return k
    }
    func updateUIView(_ k: Key, context: Context) { k.text = title; k.change = change }
    static func dismantleUIView(_ k: Key, coordinator: ()) { k.set(false) }
}
