import Foundation

private func part(_ hz: Double, _ dt: Double) -> Double { 1 - exp(-2 * Double.pi * hz * dt) }
private func unit(_ v: Double) -> Double { max(0, min(1, v)) }

/// Speed-adaptive smoothing: steadies slow movement, adds almost no delay to fast movement. Same as Smooth.java.
final class Smooth {
    var calm: Double, eager: Double
    private var lastX = 0.0, lastY = 0.0, speed = 0.0, started = false
    private(set) var x = 0.0, y = 0.0

    init(_ calm: Double, _ eager: Double) { self.calm = calm; self.eager = eager }
    func reset() { started = false }

    func add(_ nx: Double, _ ny: Double, _ time: Double) {
        if !started { started = true; x = nx; y = ny; lastX = nx; lastY = ny; speed = 0; return }
        let dt = max(0.001, min(0.1, time))
        speed += part(12, dt) * (hypot(nx - lastX, ny - lastY) / dt - speed)
        lastX = nx; lastY = ny
        let k = part(calm + eager * speed, dt)
        x += k * (nx - x)
        y += k * (ny - y)
    }
}

/// Takes hand tremor out of rotation speed and gives way to the direct signal once the hand moves clearly. Same as Steady.java.
final class Steady {
    private var past: [(x: Double, y: Double, dt: Double)] = []
    private let window: Double
    private var sx = 0.0, sy = 0.0, st = 0.0
    private(set) var x = 0.0, y = 0.0

    init(_ window: Double) { self.window = window }

    func add(_ nx: Double, _ ny: Double, _ dt: Double) {
        past.append((nx, ny, dt))
        sx += nx * dt; sy += ny * dt; st += dt
        while past.count > 1 && (st > window || past.count > 127) {
            let o = past.removeFirst()
            sx -= o.x * o.dt; sy -= o.y * o.dt; st -= o.dt
        }
        let ax = sx / st, ay = sy / st, f = unit((hypot(ax, ay) - 6) / 24)
        x = ax + f * (nx - ax)
        y = ay + f * (ny - ay)
    }
}

/// Turns phone rotation into pointer movement. Same as Motion.java. Axes are those of the screen; gravity points up, in m/s2.
final class Motion {
    enum Style: Int { case point = 1, hand = 2, tilt = 3 }
    let style: Style, steady: Double
    private let smooth: Smooth, filter: Steady, lean: Double
    private var rx = 1.0, ry = 0.0, rz = 0.0
    private(set) var dx = 0.0, dy = 0.0             // degrees right and down since the last sample

    init(_ style: Style, _ steady: Double) {        // steady: 0 quick ... 1 calm
        self.style = style
        self.steady = steady
        let k = pow(4, 0.5 - steady)
        smooth = Smooth(2.2 * k, 0.35 * k)
        filter = Steady(0.06 + 0.08 * steady)
        lean = 2.4 * k
    }

    func fresh() -> Motion { Motion(style, steady) }

    func gyro(_ wx: Double, _ wy: Double, _ wz: Double, _ ux: Double, _ uy: Double, _ uz: Double, _ dt: Double) {
        dx = 0; dy = 0
        let n = sqrt(ux * ux + uy * uy + uz * uz)
        if n < 1 || dt <= 0 || dt > 0.1 { return }
        let gx = ux / n, gy = uy / n, gz = uz / n
        if style == .tilt { tilt(gx, gy, gz, dt); return }
        let ax = 1 - gx * gx, ay = -gx * gy, az = -gx * gz, m = sqrt(ax * ax + ay * ay + az * az)
        if m > 0.25 { rx = ax / m; ry = ay / m; rz = az / m }
        var x = -(wx * gx + wy * gy + wz * gz), y: Double
        if style == .hand {
            let roll = -wx * gy * gx + wy * (1 - gy * gy) - wz * gy * gz
            x += 0.8 * roll
            y = -wx
        } else { y = -(wx * rx + wy * ry + wz * rz) }
        x *= 180 / Double.pi
        y *= 180 / Double.pi
        if style == .hand { filter.add(x, y, dt); x = filter.x; y = filter.y } else { smooth.add(x, y, dt); x = smooth.x; y = smooth.y }
        let v = hypot(x, y), calm = style == .hand ? unit((v - 0.5) / 1.5) : unit((v - 0.2) / 0.8)
        var k = calm * calm * dt
        if style == .hand { k *= min(1.7, 0.7 + v / 90) }
        dx = x * k
        dy = y * k
    }

    private var neutral = false, away = false
    private var roll0 = 0.0, pitch0 = 0.0, r1 = 0.0, r2 = 0.0, p1 = 0.0, p2 = 0.0

    private func tilt(_ gx: Double, _ gy: Double, _ gz: Double, _ dt: Double) {
        let deg = 180 / Double.pi, roll = asin(max(-1, min(1, -gx))) * deg, pitch = atan2(gy, gz) * deg
        if !neutral { neutral = true; roll0 = roll; pitch0 = pitch }
        let r = roll - roll0
        var p = pitch - pitch0
        if p > 180 { p -= 360 } else if p < -180 { p += 360 }
        let k = part(lean, dt)
        r1 += k * (r - r1); r2 += k * (r1 - r2)
        p1 += k * (p - p1); p2 += k * (p1 - p2)
        let a = hypot(r2, p2)
        away = a > (away ? 3 : 4.2)
        if !away {
            let f = 1 - exp(-dt / 5)
            roll0 += f * r2
            pitch0 += f * p2
            return
        }
        let b = a - 3, v = min(70, 0.8 * b + 0.075 * b * b)
        var ux = r2 / a, uy = p2 / a
        ux *= Motion.straight(ux, uy)
        uy *= Motion.straight(uy, r2 / a)
        dx = v * ux * dt
        dy = v * uy * dt
    }

    private static func straight(_ a: Double, _ b: Double) -> Double { unit((abs(a) / max(1e-6, abs(b)) - 0.12) / 0.25) }
}
