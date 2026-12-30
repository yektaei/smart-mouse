import XCTest
@testable import SmartMouse

/// Compares the iPhone code with reference results of the Android code (android/test/Golden.java).
final class CoreTests: XCTestCase {
    struct Golden: Decodable { let motion: [String: [Double]], typing: [[Int]] }
    private func golden() throws -> Golden {
        let u = try XCTUnwrap(Bundle(for: CoreTests.self).url(forResource: "golden", withExtension: "json"))
        return try JSONDecoder().decode(Golden.self, from: Data(contentsOf: u))
    }

    func testMotionMatchesAndroid() throws {
        let g = try golden()
        for s in 1...3 {
            let m = Motion(Motion.Style(rawValue: s)!, 0.5), want = try XCTUnwrap(g.motion[String(s)])
            var x = 0.0, y = 0.0, got: [Double] = []
            for i in 0..<600 {
                let t = Double(i) * 0.01, p = 0.5 + 0.2 * sin(t), r = 0.3 * sin(1.3 * t)
                let wx = 0.6 * sin(2.1 * t) + 0.05 * sin(50 * t), wy = 0.4 * cos(1.7 * t), wz = 0.5 * sin(1.1 * t)
                m.gyro(wx, wy, wz, -9.81 * sin(r), 9.81 * cos(r) * sin(p), 9.81 * cos(r) * cos(p), 0.01)
                x += m.dx; y += m.dy
                if i % 60 == 59 { got += [x, y] }
            }
            XCTAssertEqual(got.count, want.count)
            for (a, b) in zip(got, want) { XCTAssertEqual(a, b, accuracy: 1e-6, "style \(s)") }
        }
    }

    func testTypingMatchesAndroid() throws {
        let g = try golden()
        XCTAssertEqual(Typist.layouts.count, g.typing.count)
        for (n, want) in g.typing.enumerated() {
            let t = Typist(Typist.layouts[n])
            var got: [Int] = []
            let keys: Typist.Keys = { got += [Int($0), Int($1)] }
            for w in ["Hello", "Hallo, World! 12", "Hallo \u{20ac} @ # { } \\ \u{f1} \u{e8} \u{dc} \u{2019}x\u{201d}", "\u{633}\u{644}\u{627}\u{645}"] { t.update(w, keys) }
            t.combo(1, "z", keys)
            XCTAssertEqual(got, want, Typist.layouts[n].name)
        }
    }

    func testReportSizesFitTheMap() {
        var bits: [UInt8: Int] = [:], id: UInt8 = 0, size = 0, count = 0, i = 0
        let m = Reports.map
        while i < m.count {
            let n = [0, 1, 2, 4][Int(m[i] & 3)], v = n > 0 ? Int(m[i + 1]) : 0
            switch m[i] & 0xFC { case 0x84: id = m[i + 1]; case 0x74: size = v; case 0x94: count = v; case 0x80: bits[id, default: 0] += size * count; default: break }
            i += 1 + n
        }
        XCTAssertEqual(bits[Reports.mouseID], Reports.mouse(0, 0, 0, 0, 0).count * 8)
        XCTAssertEqual(bits[Reports.keysID], Reports.key(0, 0).count * 8)
        XCTAssertEqual(bits[Reports.mediaID], 8)
    }

    func testNothingIsLostOrReordered() {
        let o = Outbox()
        o.move(3.6, -2.2)
        o.button(0, true)
        o.move(0.6, 0)
        o.button(0, false)
        let i = [o.next()!, o.next()!, o.next()!, o.next()!]
        XCTAssertEqual(i.map(\.data), [Reports.mouse(0, 3, -2, 0, 0), Reports.mouse(1, 0, 0, 0, 0), Reports.mouse(1, 1, 0, 0, 0), Reports.mouse(0, 0, 0, 0, 0)])
        XCTAssertNil(o.next())
        o.move(10, 5)
        o.putBack(o.next()!)
        o.move(1, 1)
        XCTAssertEqual(o.next()?.data, Reports.mouse(0, 11, 5, 0, 0))
    }

    func testTaps() {
        var log: [String] = []
        let t = Taps { log.append("\($0)\($1 ? "+" : "-")") }
        t.down(1); t.up(1.1); t.down(1.2); t.up(1.3); t.down(2); t.up(3); t.down(3.1); t.cancel()
        XCTAssertEqual(log, ["0+", "0-", "1+", "1-", "0+", "0-", "0+", "0-"])
    }
}
