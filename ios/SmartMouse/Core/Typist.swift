import Foundation

struct Layout: Decodable { let name: String, lang: String, map: [UInt16] }

/// Turns text into key strokes for the keyboard layout set on the other device. Same as Typist.java.
final class Typist {
    typealias Keys = (UInt8, UInt8) -> Void         // modifiers, key

    static let layouts: [Layout] = {
        guard let u = Bundle.main.url(forResource: "layouts", withExtension: "json"), let d = try? Data(contentsOf: u) else { return [] }
        return (try? JSONDecoder().decode([Layout].self, from: d)) ?? []
    }()

    private var keys: [UInt16: [UInt8]] = [:]
    private var sent: [UInt16] = []                 // what stands on the other device from this input line

    init(_ l: Layout?) {
        let m = l?.map ?? []
        for i in stride(from: 0, to: m.count - 4, by: 5) where keys[m[i]] == nil { keys[m[i]] = m[(i + 1)...(i + 4)].map { UInt8(truncatingIfNeeded: $0) } }
    }

    private static let plain: [UInt16: UInt16] = [0x2019: 39, 0x2018: 39, 0x201C: 34, 0x201D: 34, 0x2013: 45, 0x2014: 45, 0xA0: 32, 0x202F: 32]
    private func find(_ c: UInt16) -> [UInt8]? { keys[c] ?? Typist.plain[c].flatMap { keys[$0] } }
    private func can(_ c: UInt16) -> Bool { c == 10 || c == 9 || find(c) != nil }

    private func type(_ c: UInt16, _ k: Keys) {
        if c == 10 { k(0, Reports.enter); return }
        if c == 9 { k(0, Reports.tab); return }
        guard let e = find(c) else { return }
        k(e[1], e[0])
        if e[2] != 0 { k(e[3], e[2]) }
    }

    /// Ctrl+Z and the like, wherever Z sits on that keyboard.
    func combo(_ mods: UInt8, _ letter: Character, _ k: Keys) {
        guard let c = letter.utf16.first else { return }
        if let e = keys[c], e[2] == 0 { k(mods | e[1], e[0]) } else if c >= 97 && c <= 122 { k(mods, UInt8(c - 93)) }
    }

    /// The input line changed, by typing, swiping or correction: rub out what differs and type the rest. Returns true if a character has no key.
    @discardableResult func update(_ now: String, _ k: Keys) -> Bool {
        let all = Array(now.precomposedStringWithCanonicalMapping.utf16), want = all.filter(can)
        var same = 0
        while same < want.count && same < sent.count && want[same] == sent[same] { same += 1 }
        for _ in same..<sent.count { k(0, Reports.back) }
        for c in want[same...] { type(c, k) }
        sent = want
        return want.count < all.count
    }

    func fresh() { sent = [] }
}
