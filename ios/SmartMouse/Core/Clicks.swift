import Foundation

/// Pressing a button nudges the phone. For a moment after a press, tiny movement is held back; anything larger passes at once.
final class ClickHold {
    private var hx = 0.0, hy = 0.0, until = 0.0
    func arm(_ now: Double) { until = now + 0.11 }
    func clear() { until = 0; hx = 0; hy = 0 }

    /// Movement to send now, or nil while it is held. Times in seconds.
    func add(_ mx: Double, _ my: Double, limit: Double, now: Double) -> (Double, Double)? {
        hx += mx; hy += my
        if now < until && hypot(hx, hy) <= limit { return nil }
        until = 0
        defer { hx = 0; hy = 0 }
        return hx != 0 || hy != 0 ? (hx, hy) : nil
    }
}

/// One finger as mouse buttons, without waiting: left goes down and up with the finger, a second quick touch is the right button.
final class Taps {
    static let short = 0.22, gap = 0.23
    var right = true                        // false: two quick taps are a double-click
    private let send: (Int, Bool) -> Void
    private var at = 0.0, ended = -1e9, n = 0, pressed = false

    init(_ send: @escaping (Int, Bool) -> Void) { self.send = send }

    func down(_ t: Double) {
        n = right && t - ended < Taps.gap ? 1 : 0
        ended = -1e9
        at = t
        pressed = true
        send(n, true)
    }

    func up(_ t: Double) {
        if !pressed { return }
        pressed = false
        send(n, false)
        if n == 0 && t - at < Taps.short { ended = t }
    }

    func cancel() { if pressed { send(n, false) }; pressed = false; ended = -1e9 }
}
