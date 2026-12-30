import Foundation

/// Input waiting for the Bluetooth link. Movement never queues: only its sum is kept, so nothing lags behind.
/// Presses and releases are never lost or reordered. Used from one queue only.
final class Outbox {
    struct Item { let id: UInt8; let data: Data; var dx = 0, dy = 0, wheel = 0, side = 0; var move = false }

    var scale = 1.0                         // below 1 while the precision button is held
    private var queue: [Item] = []
    private var dx = 0.0, dy = 0.0, wheel = 0.0, side = 0.0
    private(set) var buttons: UInt8 = 0

    func move(_ x: Double, _ y: Double) { dx += x * scale; dy += y * scale }
    func scroll(_ x: Double, _ y: Double) { side += x; wheel += y }

    func button(_ n: Int, _ down: Bool) {
        let b = down ? buttons | (1 << UInt8(n)) : buttons & ~(1 << UInt8(n))
        if b == buttons { return }
        if let m = takeMove() { queue.append(m) }                   // movement before the press stays before it
        buttons = b
        queue.append(Item(id: Reports.mouseID, data: Reports.mouse(b, 0, 0, 0, 0)))
    }

    func key(_ mods: UInt8, _ key: UInt8) {
        queue.append(Item(id: Reports.keysID, data: Reports.key(mods, key)))
        queue.append(Item(id: Reports.keysID, data: Reports.key(0, 0)))
    }

    func media(_ bit: UInt8) {
        queue.append(Item(id: Reports.mediaID, data: Data([bit])))
        queue.append(Item(id: Reports.mediaID, data: Data([0])))
    }

    private func takeMove() -> Item? {
        let x = max(-32767, min(32767, Int(dx))), y = max(-32767, min(32767, Int(dy)))
        let w = max(-127, min(127, Int(wheel))), s = max(-127, min(127, Int(side)))
        if x == 0 && y == 0 && w == 0 && s == 0 { return nil }
        dx -= Double(x); dy -= Double(y); wheel -= Double(w); side -= Double(s)
        return Item(id: Reports.mouseID, data: Reports.mouse(buttons, x, y, w, s), dx: x, dy: y, wheel: w, side: s, move: true)
    }

    var hasWork: Bool { !queue.isEmpty || abs(dx) >= 1 || abs(dy) >= 1 || abs(wheel) >= 1 || abs(side) >= 1 }

    func next() -> Item? { queue.isEmpty ? takeMove() : queue.removeFirst() }

    /// The link refused it: movement merges with what came since, everything else goes first next time.
    func putBack(_ i: Item) {
        if !i.move || !queue.isEmpty { queue.insert(i, at: 0); return }
        dx += Double(i.dx); dy += Double(i.dy); wheel += Double(i.wheel); side += Double(i.side)
    }

    func clear() { queue = []; dx = 0; dy = 0; wheel = 0; side = 0; buttons = 0 }

    /// Lets go of every button and key.
    func release() {
        clear()
        queue = [Item(id: Reports.mouseID, data: Reports.mouse(0, 0, 0, 0, 0)), Item(id: Reports.keysID, data: Reports.key(0, 0)), Item(id: Reports.mediaID, data: Data([0]))]
    }
}
