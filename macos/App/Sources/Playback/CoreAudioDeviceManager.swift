import CoreAudio
import Foundation

struct AudioOutputDeviceInfo: Identifiable, Equatable, Hashable, Sendable {
    var id: String { uid }
    let deviceID: AudioDeviceID
    let uid: String
    let name: String
    let nominalSampleRate: Double
}

/// Enumerates macOS CoreAudio output devices (Built-in Speakers, Headphones, AirPods, USB DACs)
/// and resolves saved UIDs (`macos.outputDeviceUID`) to live `AudioDeviceID`s.
enum CoreAudioDeviceManager {
    static func listOutputDevices() -> [AudioOutputDeviceInfo] {
        var propAddress = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDevices,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var dataSize: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(AudioObjectID(kAudioObjectSystemObject), &propAddress, 0, nil, &dataSize) == noErr,
              dataSize > 0 else {
            return []
        }

        let count = Int(dataSize) / MemoryLayout<AudioDeviceID>.stride
        var deviceIDs = [AudioDeviceID](repeating: 0, count: count)
        guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &propAddress, 0, nil, &dataSize, &deviceIDs) == noErr else {
            return []
        }

        var devices: [AudioOutputDeviceInfo] = []
        for devID in deviceIDs {
            guard hasOutputStreams(devID),
                  let uid = getStringProperty(devID, selector: kAudioDevicePropertyDeviceUID),
                  let name = getStringProperty(devID, selector: kAudioObjectPropertyName) else {
                continue
            }
            let sr = getNominalSampleRate(devID)
            devices.append(AudioOutputDeviceInfo(deviceID: devID, uid: uid, name: name, nominalSampleRate: sr))
        }
        return devices
    }

    static func resolveDeviceID(forUID uid: String?) -> AudioDeviceID? {
        guard let uid, !uid.isEmpty else { return nil }
        return listOutputDevices().first(where: { $0.uid == uid })?.deviceID
    }

    static func defaultOutputDeviceID() -> AudioDeviceID? {
        var propAddress = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var devID: AudioDeviceID = 0
        var size = UInt32(MemoryLayout<AudioDeviceID>.size)
        guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &propAddress, 0, nil, &size, &devID) == noErr,
              devID != 0 else {
            return nil
        }
        return devID
    }

    private static func hasOutputStreams(_ deviceID: AudioDeviceID) -> Bool {
        var propAddress = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyStreamConfiguration,
            mScope: kAudioDevicePropertyScopeOutput,
            mElement: kAudioObjectPropertyElementMain
        )
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(deviceID, &propAddress, 0, nil, &size) == noErr, size > 0 else {
            return false
        }
        let raw = UnsafeMutableRawPointer.allocate(byteCount: Int(size), alignment: MemoryLayout<AudioBufferList>.alignment)
        defer { raw.deallocate() }
        guard AudioObjectGetPropertyData(deviceID, &propAddress, 0, nil, &size, raw) == noErr else {
            return false
        }
        let listPtr = UnsafeMutableAudioBufferListPointer(raw.assumingMemoryBound(to: AudioBufferList.self))
        return listPtr.reduce(0) { $0 + Int($1.mNumberChannels) } > 0
    }

    private static func getStringProperty(_ deviceID: AudioDeviceID, selector: AudioObjectPropertySelector) -> String? {
        var propAddress = AudioObjectPropertyAddress(
            mSelector: selector,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var cfStr: Unmanaged<CFString>?
        var size = UInt32(MemoryLayout<Unmanaged<CFString>?>.size)
        let status = withUnsafeMutablePointer(to: &cfStr) { ptr in
            AudioObjectGetPropertyData(deviceID, &propAddress, 0, nil, &size, ptr)
        }
        guard status == noErr, let str = cfStr?.takeRetainedValue() as String? else {
            return nil
        }
        return str
    }

    private static func getNominalSampleRate(_ deviceID: AudioDeviceID) -> Double {
        var propAddress = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyNominalSampleRate,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var sr: Float64 = 44100.0
        var size = UInt32(MemoryLayout<Float64>.size)
        guard AudioObjectGetPropertyData(deviceID, &propAddress, 0, nil, &size, &sr) == noErr else {
            return 44100.0
        }
        return sr
    }
}

/// Observes CoreAudio output device list and default output device changes (hot-plugging headphones, AirPods, USB DACs).
final class CoreAudioDeviceMonitor: @unchecked Sendable {
    private let lock = NSLock()
    private var isStopped = false
    private let callbackQueue = DispatchQueue.main
    private let devicesBlock: AudioObjectPropertyListenerBlock
    private let defaultDeviceBlock: AudioObjectPropertyListenerBlock

    private static func makeDevicesAddress() -> AudioObjectPropertyAddress {
        AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDevices,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
    }

    private static func makeDefaultDeviceAddress() -> AudioObjectPropertyAddress {
        AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
    }

    init(onChange: @escaping @Sendable () -> Void) {
        self.devicesBlock = { _, _ in onChange() }
        self.defaultDeviceBlock = { _, _ in onChange() }

        let systemObject = AudioObjectID(kAudioObjectSystemObject)
        var devicesAddress = Self.makeDevicesAddress()
        var defaultDeviceAddress = Self.makeDefaultDeviceAddress()
        AudioObjectAddPropertyListenerBlock(
            systemObject,
            &devicesAddress,
            callbackQueue,
            devicesBlock
        )
        AudioObjectAddPropertyListenerBlock(
            systemObject,
            &defaultDeviceAddress,
            callbackQueue,
            defaultDeviceBlock
        )
    }

    func stop() {
        let shouldRemove = lock.withLock { () -> Bool in
            if isStopped { return false }
            isStopped = true
            return true
        }
        guard shouldRemove else { return }
        let systemObject = AudioObjectID(kAudioObjectSystemObject)
        var devicesAddress = Self.makeDevicesAddress()
        var defaultDeviceAddress = Self.makeDefaultDeviceAddress()
        AudioObjectRemovePropertyListenerBlock(
            systemObject,
            &devicesAddress,
            callbackQueue,
            devicesBlock
        )
        AudioObjectRemovePropertyListenerBlock(
            systemObject,
            &defaultDeviceAddress,
            callbackQueue,
            defaultDeviceBlock
        )
    }

    deinit {
        stop()
    }
}
