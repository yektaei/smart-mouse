import CoreBluetooth
import UIKit

/// The iPhone as a Bluetooth LE mouse and keyboard. Everything except `onState` runs on `queue`.
final class HidPeripheral: NSObject, CBPeripheralManagerDelegate {
    enum State: Equatable { case starting, off, denied, unsupported(String), waiting, asking(UUID), connected }

    let queue = DispatchQueue(label: "hid", qos: .userInteractive)
    let out = Outbox()
    var onState: (State) -> Void = { _ in }         // called on the main queue
    var beat = 0.011                                // seconds between movement reports
    private(set) var sent = 0, refused = 0

    private var manager: CBPeripheralManager!
    private var state = State.starting { didSet { if state != oldValue { let s = state; DispatchQueue.main.async { self.onState(s) } } } }
    private var pending: [CBMutableService] = []
    private var reports: [UInt8: CBMutableCharacteristic] = [:]
    private var values: [CBUUID: Data] = [:]
    private var centrals: [UUID: CBCentral] = [:]
    private var active: UUID?
    private var blocked = false, last = 0.0, timer: DispatchSourceTimer?, running = false
    private var mode = Data([1])
    private var trusted = Set(UserDefaults.standard.stringArray(forKey: "trusted") ?? [])

    /// iOS accepts these services only when their number is written out in full.
    private static func full(_ n: String) -> CBUUID { CBUUID(string: "0000\(n)-0000-1000-8000-00805F9B34FB") }

    func start() { queue.async { if self.manager == nil { self.manager = CBPeripheralManager(delegate: self, queue: self.queue) } } }

    // MARK: building the mouse

    private func readable(_ n: String, _ d: Data, secret: Bool = true) -> CBMutableCharacteristic {
        let id = Self.full(n)
        values[id] = d
        return CBMutableCharacteristic(type: id, properties: .read, value: nil, permissions: secret ? .readEncryptionRequired : .readable)
    }

    private func build() {
        reports = [:]
        let hid = CBMutableService(type: Self.full("1812"), primary: true)
        var parts: [CBMutableCharacteristic] = [
            readable("2A4A", Data([0x11, 0x01, 0x00, 0x02])),       // HID 1.11, may be reconnected
            readable("2A4B", Data(Reports.map)),
            CBMutableCharacteristic(type: Self.full("2A4C"), properties: .writeWithoutResponse, value: nil, permissions: .writeEncryptionRequired),
            CBMutableCharacteristic(type: Self.full("2A4E"), properties: [.read, .writeWithoutResponse], value: nil, permissions: [.readable, .writeable]),
        ]
        for id in [Reports.mouseID, Reports.keysID, Reports.mediaID] {
            let c = CBMutableCharacteristic(type: Self.full("2A4D"), properties: [.read, .notifyEncryptionRequired], value: nil, permissions: .readEncryptionRequired)
            c.descriptors = [CBMutableDescriptor(type: Self.full("2908"), value: Data([id, 1]))]     // which report this is, and that it is input
            reports[id] = c
            parts.append(c)
        }
        hid.characteristics = parts
        let info = CBMutableService(type: Self.full("180A"), primary: true)
        info.characteristics = [readable("2A29", Data("Smart-Mouse".utf8), secret: false), readable("2A50", Data([1, 0xFF, 0xFF, 1, 0, 1, 0]), secret: false)]
        let battery = CBMutableService(type: Self.full("180F"), primary: true)
        battery.characteristics = [readable("2A19", Data([100]), secret: false)]
        pending = [info, battery, hid]
        manager.removeAllServices()
        addNext()
    }

    private func addNext() { if pending.isEmpty { advertise() } else { manager.add(pending[0]) } }

    func peripheralManager(_ p: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        if let e = error, service.uuid == Self.full("1812") { pending = []; state = .unsupported(e.localizedDescription); return }
        if !pending.isEmpty { pending.removeFirst() }               // the two side services are welcome but not essential
        addNext()
    }

    private func advertise() {
        guard running, active == nil, manager.state == .poweredOn, pending.isEmpty, !reports.isEmpty else { return }
        if !manager.isAdvertising {                                 // here the short number is needed, the long one does not fit
            manager.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [CBUUID(string: "1812")], CBAdvertisementDataLocalNameKey: "Smart-Mouse"])
        }
        state = .waiting
    }

    func peripheralManagerDidStartAdvertising(_ p: CBPeripheralManager, error: Error?) {
        if let e = error { state = .unsupported(e.localizedDescription) }
    }

    func peripheralManagerDidUpdateState(_ p: CBPeripheralManager) {
        switch p.state {
        case .poweredOn: build()
        case .poweredOff: drop(); state = .off
        case .unauthorized: drop(); state = .denied
        case .unsupported: state = .unsupported("This device has no Bluetooth LE.")
        default: drop(); state = .starting
        }
    }

    private func drop() { centrals = [:]; active = nil; blocked = false; out.clear() }

    // MARK: the other device

    func peripheralManager(_ p: CBPeripheralManager, central c: CBCentral, didSubscribeTo ch: CBCharacteristic) {
        guard let r = reports.first(where: { $0.value === ch }) else { return }
        centrals[c.identifier] = c
        p.setDesiredConnectionLatency(.low, for: c)
        p.updateValue(empty(r.key), for: r.value, onSubscribedCentrals: [c])       // some devices wait for a first report
        if active == nil {
            if trusted.contains(c.identifier.uuidString) { use(c.identifier) } else { state = .asking(c.identifier) }
        }
    }

    func peripheralManager(_ p: CBPeripheralManager, central c: CBCentral, didUnsubscribeFrom ch: CBCharacteristic) {
        centrals[c.identifier] = nil
        if active == c.identifier { active = nil; out.clear(); advertise() }
        else if state == .asking(c.identifier) { advertise() }
    }

    private func use(_ id: UUID) {
        active = id
        manager.stopAdvertising()
        out.clear()
        blocked = false
        state = .connected
    }

    /// The user's answer for a device that is new to this app. Nothing is sent to it before a yes.
    func answer(_ id: UUID, _ yes: Bool) {
        queue.async {
            guard self.centrals[id] != nil else { self.advertise(); return }
            if yes {
                self.trusted.insert(id.uuidString)
                UserDefaults.standard.set(Array(self.trusted), forKey: "trusted")
                self.use(id)
            } else { self.centrals[id] = nil; self.advertise() }
        }
    }

    func forgetAll() { queue.async { self.trusted = []; UserDefaults.standard.removeObject(forKey: "trusted"); self.active = nil; self.centrals = [:]; self.out.clear(); if self.manager?.state == .poweredOn { self.build() } } }

    /// Works only while the app is in front: iOS stops it otherwise, so everything is let go first.
    func run(_ on: Bool) {
        queue.async {
            self.running = on
            if on { if case .asking = self.state { return }; self.advertise() } else if self.manager != nil { self.out.release(); self.pump(all: true); self.manager.stopAdvertising() }
        }
    }

    private func empty(_ id: UInt8) -> Data { id == Reports.mouseID ? Reports.mouse(0, 0, 0, 0, 0) : id == Reports.keysID ? Reports.key(0, 0) : Data([0]) }

    func peripheralManager(_ p: CBPeripheralManager, didReceiveRead r: CBATTRequest) {
        let ch = r.characteristic
        let d: Data
        if let rep = reports.first(where: { $0.value === ch }) { d = empty(rep.key) }
        else if ch.uuid == Self.full("2A4E") { d = mode }
        else if let v = values[ch.uuid] { d = v }
        else { p.respond(to: r, withResult: .attributeNotFound); return }
        if r.offset > d.count { p.respond(to: r, withResult: .invalidOffset); return }     // long answers are read in pieces
        r.value = d.subdata(in: r.offset..<d.count)
        p.respond(to: r, withResult: .success)
    }

    func peripheralManager(_ p: CBPeripheralManager, didReceiveWrite rs: [CBATTRequest]) {
        for r in rs where r.characteristic.uuid == Self.full("2A4E") { if let v = r.value, v.count == 1 { mode = v } }
        if let f = rs.first { p.respond(to: f, withResult: .success) }
    }

    // MARK: sending

    /// Do something with the outbox and send it as soon as the link allows.
    func act(_ work: @escaping @Sendable (Outbox) -> Void) { queue.async { self.now(work) } }

    /// The same, for code that already runs on `queue`.
    func now(_ work: (Outbox) -> Void) {
        guard active != nil else { return }
        work(out)
        pump()
    }

    private func pump(all: Bool = false) {
        guard let id = active, let c = centrals[id], !blocked else { return }
        let t = ProcessInfo.processInfo.systemUptime
        if !all && t < last + beat { wake(last + beat - t); return }
        var n = 0
        while n < 5, let i = out.next() {
            guard let ch = reports[i.id] else { continue }
            if !manager.updateValue(i.data, for: ch, onSubscribedCentrals: [c]) { out.putBack(i); blocked = true; refused += 1; break }
            sent += 1
            n += 1
            if i.move { break }                                     // one movement report per beat, so nothing piles up
        }
        last = t
        if out.hasWork && !blocked { wake(beat) }
    }

    private func wake(_ s: Double) {
        if timer != nil { return }
        let t = DispatchSource.makeTimerSource(flags: .strict, queue: queue)
        t.schedule(deadline: .now() + s, leeway: .microseconds(200))
        t.setEventHandler { [weak self] in self?.timer = nil; self?.pump() }
        timer = t
        t.resume()
    }

    func peripheralManagerIsReady(toUpdateSubscribers p: CBPeripheralManager) { blocked = false; pump(all: true) }
}
