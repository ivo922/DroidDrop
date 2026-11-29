import CryptoKit
import Foundation
import ImageIO
import UniformTypeIdentifiers

/// Rules and wire helpers for clipboard images (SPEC §4.2, §8).
public enum ClipboardImageRules {
    public static let maxImageBytes = 16 * 1024 * 1024
    public static let chunkSize = 262_144
    public static let supportedMimes: Set<String> = ["image/png", "image/jpeg", "image/webp"]

    public static func isSupportedMime(_ mime: String) -> Bool {
        supportedMimes.contains(mime)
    }

    public static func acceptIncoming(mime: String, size: Int) -> Bool {
        isSupportedMime(mime) && size >= 1 && size <= maxImageBytes
    }

    public static func sha256Data(_ data: Data) -> Data {
        Data(SHA256.hash(data: data))
    }

    public static func sha256Hex(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    /// Encodes a `clip_image` control frame followed by ordered chunk frames covering `[0, data.count)`.
    public static func frames(id: String, mime: String, sha256: String, data: Data, chunkSize: Int = chunkSize) -> [Frame] {
        guard !data.isEmpty, chunkSize >= 1, chunkSize <= FrameLimits.maxChunkData,
              let control = try? MessageCodec.encode(.clipImage(id: id, mime: mime, size: data.count, sha256: sha256)) else {
            return []
        }
        var result: [Frame] = [.control(control)]
        var offset = 0
        while offset < data.count {
            let end = min(offset + chunkSize, data.count)
            let startIndex = data.index(data.startIndex, offsetBy: offset)
            let endIndex = data.index(data.startIndex, offsetBy: end)
            result.append(.chunk(transferId: id, offset: UInt64(offset), data: Data(data[startIndex..<endIndex])))
            offset = end
        }
        return result
    }

    /// Transcodes any ImageIO-supported bitmap (e.g. TIFF or WebP) into PNG bytes.
    public static func convertToPNG(_ data: Data) -> Data? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let cgImage = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
            return nil
        }
        let out = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(out, UTType.png.identifier as CFString, 1, nil) else {
            return nil
        }
        CGImageDestinationAddImage(destination, cgImage, nil)
        guard CGImageDestinationFinalize(destination) else { return nil }
        return out as Data
    }
}

/// A verified clipboard image received from the peer.
public struct ReceivedClipImage: Equatable, Sendable {
    public let id: String
    public let mime: String
    public let data: Data
    public let sha256: String

    public init(id: String, mime: String, data: Data, sha256: String) {
        self.id = id
        self.mime = mime
        self.data = data
        self.sha256 = sha256
    }
}

/// Reassembles incoming `clip_image` chunks for one peer session (SPEC §4.2, §8). Not thread-safe; confine to one queue.
public struct ClipboardImageReceiver: Sendable {
    private struct Active {
        let id: String
        let mime: String
        let size: Int
        let sha256: String
        var buffer: Data
    }

    private var active: Active?

    public init() {}

    /// Starts receiving a new clipboard image, superseding any in-progress one.
    /// Unsupported mimes and oversized images are ignored without error.
    public mutating func start(id: String, mime: String, size: Int, sha256: String) {
        active = nil
        guard ClipboardImageRules.acceptIncoming(mime: mime, size: size) else { return }
        active = Active(id: id, mime: mime, size: size, sha256: sha256, buffer: Data())
    }

    /// Feeds one chunk frame. `consumed` is true when `transferId` belonged to the active clipboard image.
    /// `completed` is non-nil once all `size` bytes arrive in order and match `sha256`.
    public mutating func chunk(transferId: String, offset: UInt64, data: Data) -> (consumed: Bool, completed: ReceivedClipImage?) {
        guard var current = active, current.id == transferId else { return (false, nil) }
        guard offset == UInt64(current.buffer.count),
              data.count <= current.size - current.buffer.count else {
            active = nil
            return (true, nil)
        }
        current.buffer.append(data)
        if current.buffer.count < current.size {
            active = current
            return (true, nil)
        }
        active = nil
        guard ClipboardImageRules.sha256Hex(current.buffer) == current.sha256 else {
            return (true, nil)
        }
        return (true, ReceivedClipImage(id: current.id, mime: current.mime, data: current.buffer, sha256: current.sha256))
    }

    public mutating func reset() {
        active = nil
    }
}

/// Per-peer `ClipboardImageReceiver` table. Confine all calls to the server's serial queue.
public final class ClipboardImageInbox: @unchecked Sendable {
    private var receivers: [Data: ClipboardImageReceiver] = [:]

    public init() {}

    public func start(from fingerprint: Data, id: String, mime: String, size: Int, sha256: String) {
        receivers[fingerprint, default: ClipboardImageReceiver()].start(id: id, mime: mime, size: size, sha256: sha256)
    }

    public func chunk(from fingerprint: Data, transferId: String, offset: UInt64, data: Data) -> (consumed: Bool, completed: ReceivedClipImage?) {
        guard receivers[fingerprint] != nil else { return (false, nil) }
        return receivers[fingerprint]!.chunk(transferId: transferId, offset: offset, data: data)
    }

    public func reset(fingerprint: Data) {
        receivers.removeValue(forKey: fingerprint)
    }
}
