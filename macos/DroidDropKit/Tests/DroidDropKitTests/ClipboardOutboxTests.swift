import Foundation
import Testing
@testable import DroidDropKit

@Suite struct ClipboardOutboxTests {
    func makeOutbox() -> ClipboardOutbox {
        var next = 0
        return ClipboardOutbox(makeID: {
            next += 1
            return "id-\(next)"
        })
    }

    func plain(_ text: String?, extra: [String] = []) -> PasteboardContents {
        PasteboardContents(types: ["public.utf8-plain-text"] + extra, text: text)
    }

    @Test func firstPollOnlyRecordsBaseline() {
        var outbox = makeOutbox()
        #expect(outbox.poll(changeCount: 1) { plain("at launch") } == nil)
        #expect(outbox.poll(changeCount: 1) { plain("at launch") } == nil)
        #expect(outbox.poll(changeCount: 2) { plain("copied") } == .clip(id: "id-1", mime: "text/plain", text: "copied"))
    }

    @Test func unchangedCountDoesNotReadContents() {
        var outbox = makeOutbox()
        var reads = 0
        _ = outbox.poll(changeCount: 5) { reads += 1; return plain("x") }
        _ = outbox.poll(changeCount: 5) { reads += 1; return plain("x") }
        #expect(reads <= 1)
    }

    @Test func skipsConcealedAndTransient() {
        var outbox = makeOutbox()
        _ = outbox.poll(changeCount: 0) { plain(nil) }
        #expect(outbox.poll(changeCount: 1) { plain("hunter2", extra: ["org.nspasteboard.ConcealedType"]) } == nil)
        #expect(outbox.poll(changeCount: 2) { plain("otp", extra: ["org.nspasteboard.TransientType"]) } == nil)
        #expect(outbox.poll(changeCount: 3) { plain("fine") } == .clip(id: "id-1", mime: "text/plain", text: "fine"))
    }

    @Test func skipsFinderFileCopies() {
        var outbox = makeOutbox()
        _ = outbox.poll(changeCount: 0) { plain(nil) }
        #expect(outbox.poll(changeCount: 1) { plain("report.pdf", extra: ["public.file-url"]) } == nil)
    }

    @Test func skipsEmptyAndNonText() {
        var outbox = makeOutbox()
        _ = outbox.poll(changeCount: 0) { plain(nil) }
        #expect(outbox.poll(changeCount: 1) { PasteboardContents(types: ["public.png"], text: nil) } == nil)
        #expect(outbox.poll(changeCount: 2) { plain("") } == nil)
    }

    @Test func limitCountsUTF8Bytes() {
        var outbox = makeOutbox()
        _ = outbox.poll(changeCount: 0) { plain(nil) }
        #expect(outbox.poll(changeCount: 1) { plain(String(repeating: "a", count: 262_144)) } != nil)
        #expect(outbox.poll(changeCount: 2) { plain(String(repeating: "a", count: 262_145)) } == nil)
        #expect(outbox.poll(changeCount: 3) { plain(String(repeating: "€", count: 87_382)) } == nil) // 262 146 bytes
        #expect(outbox.poll(changeCount: 4) { plain(String(repeating: "€", count: 87_381)) } != nil) // 262 143 bytes
    }

    @Test func skipsClipsWhoseFrameWouldExceedTheLimit() {
        var outbox = makeOutbox()
        _ = outbox.poll(changeCount: 0) { plain(nil) }
        // 100 000 bytes of text, but each U+0001 is escaped to six bytes of JSON: 600 000 > 524 288.
        #expect(outbox.poll(changeCount: 1) { plain(String(repeating: "\u{1}", count: 100_000)) } == nil)
        #expect(outbox.poll(changeCount: 2) { plain(String(repeating: "\n", count: 200_000)) } != nil)
    }

    @Test func skipsTextJustReceivedFromPhone() {
        var outbox = makeOutbox()
        _ = outbox.poll(changeCount: 0) { plain(nil) }
        outbox.noteRemote(text: "from phone")
        #expect(outbox.poll(changeCount: 1) { plain("from phone") } == nil)
        #expect(outbox.poll(changeCount: 2) { plain("other") } == .clip(id: "id-1", mime: "text/plain", text: "other"))
    }

    @Test func noteAppliedSkipsThatChange() {
        var outbox = makeOutbox()
        _ = outbox.poll(changeCount: 1) { plain(nil) }
        outbox.noteApplied(text: "x", changeCount: 2)
        var reads = 0
        #expect(outbox.poll(changeCount: 2) { reads += 1; return plain("x") } == nil)
        #expect(reads == 0)
    }

    @Test func noteAppliedBeforeBaselineKeepsFirstPollAsBaseline() {
        var outbox = makeOutbox()
        outbox.noteApplied(text: "x", changeCount: 5)
        #expect(outbox.poll(changeCount: 5) { plain("x") } == nil)
        #expect(outbox.poll(changeCount: 6) { plain("x") } == nil)
        #expect(outbox.poll(changeCount: 7) { plain("y") } == .clip(id: "id-1", mime: "text/plain", text: "y"))
    }

    @Test func sendsImageWhenNoTextPresent() {
        var outbox = makeOutbox()
        let bytes = Data([0x89, 0x50, 0x4E, 0x47])
        let sha = ClipboardImageRules.sha256Hex(bytes)
        _ = outbox.pollPayload(changeCount: 0) { plain(nil) }
        let payload = outbox.pollPayload(changeCount: 1) {
            PasteboardContents(types: ["public.png"], text: nil, image: PasteboardImage(mime: "image/png", data: bytes))
        }
        #expect(payload == .image(id: "id-1", mime: "image/png", sha256: sha, data: bytes))
    }

    @Test func prefersTextWhenBothTextAndImageExist() {
        var outbox = makeOutbox()
        let bytes = Data([0x89, 0x50, 0x4E, 0x47])
        _ = outbox.pollPayload(changeCount: 0) { plain(nil) }
        let payload = outbox.pollPayload(changeCount: 1) {
            PasteboardContents(types: ["public.utf8-plain-text", "public.png"], text: "cells",
                               image: PasteboardImage(mime: "image/png", data: bytes))
        }
        #expect(payload == .text(.clip(id: "id-1", mime: "text/plain", text: "cells")))
    }

    @Test func skipsOversizedUnsupportedAndConcealedImages() {
        var outbox = makeOutbox()
        _ = outbox.pollPayload(changeCount: 0) { plain(nil) }
        let tooBig = Data(count: ClipboardImageRules.maxImageBytes + 1)
        #expect(outbox.pollPayload(changeCount: 1) {
            PasteboardContents(types: ["public.png"], text: nil, image: PasteboardImage(mime: "image/png", data: tooBig))
        } == nil)
        #expect(outbox.pollPayload(changeCount: 2) {
            PasteboardContents(types: ["image/gif"], text: nil, image: PasteboardImage(mime: "image/gif", data: Data([1, 2])))
        } == nil)
        #expect(outbox.pollPayload(changeCount: 3) {
            PasteboardContents(types: ["public.png", "public.file-url"], text: nil,
                               image: PasteboardImage(mime: "image/png", data: Data([1, 2])))
        } == nil)
    }

    @Test func skipsImageJustAppliedFromPhone() {
        var outbox = makeOutbox()
        let bytes = Data([1, 2, 3, 4])
        _ = outbox.pollPayload(changeCount: 1) { plain(nil) }
        outbox.noteApplied(imageData: bytes, changeCount: 2)
        var reads = 0
        #expect(outbox.pollPayload(changeCount: 2) {
            reads += 1
            return PasteboardContents(types: ["public.png"], text: nil, image: PasteboardImage(mime: "image/png", data: bytes))
        } == nil)
        #expect(reads == 0)
        // Even if changeCount bumps, same bytes are still skipped via lastRemoteHash.
        #expect(outbox.pollPayload(changeCount: 3) {
            PasteboardContents(types: ["public.png"], text: nil, image: PasteboardImage(mime: "image/png", data: bytes))
        } == nil)
    }
}
