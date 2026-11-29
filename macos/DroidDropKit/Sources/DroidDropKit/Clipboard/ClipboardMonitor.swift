import AppKit
import UniformTypeIdentifiers

/// Polls a pasteboard on the main run loop and hands each new clip to `sendPayload`.
/// Run it only while a phone is connected: reading the pasteboard may raise a macOS access alert.
@MainActor
public final class ClipboardMonitor {
    public static let pollInterval: TimeInterval = 0.5

    private let pasteboard: NSPasteboard
    private var outbox: ClipboardOutbox
    private let send: (ClipboardPayload) -> Void
    private(set) var timer: Timer?

    public init(pasteboard: NSPasteboard = .general, outbox: ClipboardOutbox = ClipboardOutbox(),
                send: @escaping (ClipboardPayload) -> Void) {
        self.pasteboard = pasteboard
        self.outbox = outbox
        self.send = send
    }

    /// Idempotent. Each start takes a new baseline, so copies made while stopped are never sent.
    public func start() {
        guard timer == nil else { return }
        outbox.resetBaseline()
        tick()
        let timer = Timer.scheduledTimer(withTimeInterval: Self.pollInterval, repeats: true) { [weak self] timer in
            MainActor.assumeIsolated {
                guard let self else { return timer.invalidate() }
                self.tick()
            }
        }
        timer.tolerance = 0.1
        self.timer = timer
    }

    public func stop() {
        timer?.invalidate()
        timer = nil
    }

    /// Writes a text clip from the phone and records it so it is not sent back. False when the pasteboard refused it.
    @discardableResult
    public func apply(_ text: String) -> Bool {
        pasteboard.clearContents()
        guard pasteboard.setString(text, forType: .string) else { return false }
        outbox.noteApplied(text: text, changeCount: pasteboard.changeCount)
        return true
    }

    /// Writes an image clip from the phone and records it so it is not sent back. False when unsupported or refused.
    @discardableResult
    public func applyImage(mime: String, data: Data) -> Bool {
        guard ClipboardImageRules.acceptIncoming(mime: mime, size: data.count) else { return false }
        let type: NSPasteboard.PasteboardType
        let written: Data
        switch mime {
        case "image/png":
            type = .png
            written = data
        case "image/jpeg":
            type = NSPasteboard.PasteboardType(UTType.jpeg.identifier)
            written = data
        case "image/webp":
            // Many macOS apps (Preview, Notes, Mail) do not paste raw WebP; transcode to PNG when possible.
            if let png = ClipboardImageRules.convertToPNG(data), !png.isEmpty {
                type = .png
                written = png
            } else {
                type = NSPasteboard.PasteboardType(UTType.webP.identifier)
                written = data
            }
        default:
            return false
        }
        pasteboard.clearContents()
        guard pasteboard.setData(written, forType: type) else { return false }
        outbox.noteApplied(imageData: written, changeCount: pasteboard.changeCount)
        return true
    }

    func tick() {
        let pasteboard = pasteboard
        if let payload = outbox.pollPayload(changeCount: pasteboard.changeCount, contents: { .read(from: pasteboard) }) {
            send(payload)
        }
    }
}
