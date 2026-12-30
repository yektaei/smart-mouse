import CoreMotion
import UIKit

/// Reads the motion sensors and moves the mouse. Runs only in Motion mode while connected. Its state belongs to the queue of the link.
final class AimSensor {
    private let manager = CMMotionManager(), hid: HidPeripheral, ops = OperationQueue(), hold = ClickHold()
    private var motion = Motion(.point, 0.5), gain = 30.0, turn = 0, last = 0.0, quiet = 0.0, paused = false

    init(_ h: HidPeripheral) { hid = h; ops.underlyingQueue = h.queue; ops.maxConcurrentOperationCount = 1 }

    var available: Bool { manager.isDeviceMotionAvailable }

    func set(_ style: Motion.Style, steady: Double, gain g: Double) {
        hid.queue.async {
            self.gain = g
            if self.motion.style != style || self.motion.steady != steady { self.motion = Motion(style, steady) }
        }
    }

    func turned(_ o: UIInterfaceOrientation) {
        let t = o == .landscapeRight ? 1 : o == .portraitUpsideDown ? 2 : o == .landscapeLeft ? 3 : 0
        hid.queue.async { self.turn = t }
    }

    func pause(_ p: Bool) {
        hid.queue.async {
            if self.paused && !p { self.restart(0.04) }             // start again from the new way of holding it
            self.paused = p
        }
    }

    func click() { hid.queue.async { self.hold.arm(ProcessInfo.processInfo.systemUptime) } }

    private func restart(_ wait: Double) {
        motion = motion.fresh()
        hold.clear()
        last = 0
        quiet = ProcessInfo.processInfo.systemUptime + wait
    }

    func run(_ on: Bool) {
        if on == manager.isDeviceMotionActive || on && !available { return }
        if !on { manager.stopDeviceMotionUpdates(); return }
        hid.queue.async { self.paused = false; self.restart(0.25) }
        manager.deviceMotionUpdateInterval = 0.01
        manager.startDeviceMotionUpdates(to: ops) { [weak self] m, _ in if let m = m { self?.sample(m) } }
    }

    private func flat(_ x: Double, _ y: Double) -> (Double, Double) { turn == 1 ? (-y, x) : turn == 2 ? (-x, -y) : turn == 3 ? (y, -x) : (x, y) }

    private func sample(_ m: CMDeviceMotion) {
        let dt = last == 0 ? 0 : m.timestamp - last
        last = m.timestamp
        if paused { return }
        let (wx, wy) = flat(m.rotationRate.x, m.rotationRate.y), (gx, gy) = flat(m.gravity.x, m.gravity.y)
        motion.gyro(wx, wy, m.rotationRate.z, -9.81 * gx, -9.81 * gy, -9.81 * m.gravity.z, dt)      // iOS gives gravity pointing down
        let t = ProcessInfo.processInfo.systemUptime
        if t < quiet || motion.dx == 0 && motion.dy == 0 { return }
        if let (x, y) = hold.add(motion.dx * gain, motion.dy * gain, limit: 0.25 * gain, now: t) { hid.now { $0.move(x, y) } }
    }
}
