import AppKit
import CryptoKit
import UniformTypeIdentifiers

/// nspasteboard.org markers: password managers set them, and clipboard tools must not sync or keep such items.
public enum PasteboardMarkers {
    public static let concealed = NSPasteboard.PasteboardType("org.nspasteboard.ConcealedType")
    public static let transient = NSPasteboard.PasteboardType("org.nspasteboard.TransientType")
}

/// An image read from the local pasteboard in a wire-supported format.
public struct PasteboardImage: Equatable, Sendable {
    public var mime: String
    public var data: Data

    public init(mime: String, data: Data) {
        self.mime = mime
        self.data = data
    }
}

/// A local pasteboard change ready to be sent to the phone.
public enum ClipboardPayload: Equatable, Sendable {
    case text(Message)
    case image(id: String, mime: String, sha256: String, data: Data)

    public func frames(chunkSize: Int = ClipboardImageRules.chunkSize) -> [Frame] {
        switch self {
        case .text(let message):
            guard let encoded = try? MessageCodec.encode(message) else { return [] }
            return [.control(encoded)]
        case let .image(id, mime, sha256, data):
            return ClipboardImageRules.frames(id: id, mime: mime, sha256: sha256, data: data, chunkSize: chunkSize)
        }
    }
}

/// The parts of a pasteboard the outbox decides on.
public struct PasteboardContents: Equatable, Sendable {
    public var types: [String]
    public var text: String?
    public var image: PasteboardImage?

    public init(types: [String], text: String?, image: PasteboardImage? = nil) {
        self.types = types
        self.text = text
        self.image = image
    }

    /// Reads types first and leaves the contents of skipped items unread: reading them may raise a macOS access alert.
    public static func read(from pasteboard: NSPasteboard) -> PasteboardContents {
        let types = pasteboard.types?.map(\.rawValue) ?? []
        guard ClipboardOutbox.skippedTypes.isDisjoint(with: types) else { return PasteboardContents(types: types, text: nil) }
        if let text = pasteboard.string(forType: .string), !text.isEmpty {
            return PasteboardContents(types: types, text: text)
        }
        return PasteboardContents(types: types, text: nil, image: readImage(from: pasteboard, types: Set(types)))
    }

    private static func readImage(from pasteboard: NSPasteboard, types: Set<String>) -> PasteboardImage? {
        if types.contains(UTType.png.identifier),
           let data = pasteboard.data(forType: .png), !data.isEmpty {
            return PasteboardImage(mime: "image/png", data: data)
        }
        let jpegType = NSPasteboard.PasteboardType(UTType.jpeg.identifier)
        if types.contains(UTType.jpeg.identifier),
           let data = pasteboard.data(forType: jpegType), !data.isEmpty {
            return PasteboardImage(mime: "image/jpeg", data: data)
        }
        let webpType = NSPasteboard.PasteboardType(UTType.webP.identifier)
        if types.contains(UTType.webP.identifier),
           let data = pasteboard.data(forType: webpType), !data.isEmpty {
            return PasteboardImage(mime: "image/webp", data: data)
        }
        if types.contains(UTType.tiff.identifier),
           let tiff = pasteboard.data(forType: .tiff), !tiff.isEmpty,
           let png = ClipboardImageRules.convertToPNG(tiff), !png.isEmpty {
            return PasteboardImage(mime: "image/png", data: png)
        }
        return nil
    }
}

/// Decides which local pasteboard changes become `clip` or `clip_image` payloads (SPEC §4.2, §8). No I/O.
///
/// The first poll only records the baseline, so the pasteboard at launch is never sent, and
/// nothing is queued: a change is offered once, when it is first seen.
public struct ClipboardOutbox {
    public static let maxTextBytes = 262_144
    /// Password managers (nspasteboard.org markers) and Finder file copies, whose text is only the file name.
    public static let skippedTypes: Set<String> = [
        PasteboardMarkers.concealed.rawValue,
        PasteboardMarkers.transient.rawValue,
        NSPasteboard.PasteboardType.fileURL.rawValue,
    ]

    private let makeID: () -> String
    private var lastChangeCount: Int?
    private var lastRemoteHash: Data?

    public init(makeID: @escaping () -> String = { UUID().uuidString.lowercased() }) {
        self.makeID = makeID
    }

    /// The text clip to send for this poll, or nil. `contents` is called only when `changeCount` changed.
    public mutating func poll(changeCount: Int, contents: () -> PasteboardContents) -> Message? {
        guard case .text(let message)? = pollPayload(changeCount: changeCount, contents: contents) else { return nil }
        return message
    }

    /// The text or image clip to send for this poll, or nil. `contents` is called only when `changeCount` changed.
    public mutating func pollPayload(changeCount: Int, contents: () -> PasteboardContents) -> ClipboardPayload? {
        guard let last = lastChangeCount else {
            lastChangeCount = changeCount
            return nil
        }
        guard changeCount != last else { return nil }
        lastChangeCount = changeCount

        let current = contents()
        guard Self.skippedTypes.isDisjoint(with: current.types) else { return nil }

        if let text = current.text, !text.isEmpty {
            guard text.utf8.count <= Self.maxTextBytes,
                  Self.hash(text) != lastRemoteHash else { return nil }
            let clip = Message.clip(id: makeID(), mime: "text/plain", text: text)
            // JSON escaping can more than double the text (U+0001 becomes six bytes), so check the frame too.
            guard let encoded = try? MessageCodec.encode(clip), encoded.count <= FrameLimits.maxControlPayload else { return nil }
            return .text(clip)
        }

        if let image = current.image, !image.data.isEmpty {
            guard ClipboardImageRules.acceptIncoming(mime: image.mime, size: image.data.count) else { return nil }
            let digest = ClipboardImageRules.sha256Data(image.data)
            guard digest != lastRemoteHash else { return nil }
            let sha = digest.map { String(format: "%02x", $0) }.joined()
            return .image(id: makeID(), mime: image.mime, sha256: sha, data: image.data)
        }

        return nil
    }

    /// Makes the next poll record a new baseline, so changes made in between are never sent.
    public mutating func resetBaseline() {
        lastChangeCount = nil
    }

    /// Records the text of a clip applied from the phone so it is not sent back.
    public mutating func noteRemote(text: String) {
        lastRemoteHash = Self.hash(text)
    }

    /// Records the raw bytes of an image clip applied from the phone so it is not sent back.
    public mutating func noteRemote(imageData: Data) {
        lastRemoteHash = ClipboardImageRules.sha256Data(imageData)
    }

    /// Records a clip applied from the phone and, once a baseline exists, takes its `changeCount` as seen,
    /// so the next poll does not even read it.
    public mutating func noteApplied(text: String, changeCount: Int) {
        noteRemote(text: text)
        if lastChangeCount != nil { lastChangeCount = changeCount }
    }

    /// Records an image applied from the phone and, once a baseline exists, takes its `changeCount` as seen.
    public mutating func noteApplied(imageData: Data, changeCount: Int) {
        noteRemote(imageData: imageData)
        if lastChangeCount != nil { lastChangeCount = changeCount }
    }

    private static func hash(_ text: String) -> Data {
        Data(SHA256.hash(data: Data(text.utf8)))
    }
}
