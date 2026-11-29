import AppKit
import Foundation
import ImageIO
import Testing
import UniformTypeIdentifiers
@testable import DroidDropKit

@Suite struct ClipboardImageTests {
    private let id1 = "6f1c0d2e-8a4b-4c3d-9e5f-0a1b2c3d4e5f"
    private let id2 = "1a2b3c4d-5e6f-4a1b-8c2d-3e4f5a6b7c8d"

    static func samplePNG() -> Data {
        let rep = NSBitmapImageRep(
            bitmapDataPlanes: nil,
            pixelsWide: 2,
            pixelsHigh: 2,
            bitsPerSample: 8,
            samplesPerPixel: 4,
            hasAlpha: true,
            isPlanar: false,
            colorSpaceName: .deviceRGB,
            bytesPerRow: 0,
            bitsPerPixel: 0
        )!
        rep.setColor(.red, atX: 0, y: 0)
        return rep.representation(using: .png, properties: [:])!
    }

    static func sampleTIFF() -> Data {
        let rep = NSBitmapImageRep(
            bitmapDataPlanes: nil,
            pixelsWide: 2,
            pixelsHigh: 2,
            bitsPerSample: 8,
            samplesPerPixel: 4,
            hasAlpha: true,
            isPlanar: false,
            colorSpaceName: .deviceRGB,
            bytesPerRow: 0,
            bitsPerPixel: 0
        )!
        rep.setColor(.blue, atX: 0, y: 0)
        return rep.tiffRepresentation!
    }

    static func sampleJPEG() -> Data {
        let rep = NSBitmapImageRep(
            bitmapDataPlanes: nil,
            pixelsWide: 2,
            pixelsHigh: 2,
            bitsPerSample: 8,
            samplesPerPixel: 3,
            hasAlpha: false,
            isPlanar: false,
            colorSpaceName: .deviceRGB,
            bytesPerRow: 0,
            bitsPerPixel: 0
        )!
        return rep.representation(using: .jpeg, properties: [.compressionFactor: 0.9])!
    }

    @Test func framesSplitExactAndPartialChunks() throws {
        let data = Data((0..<10).map { UInt8($0) })
        let sha = ClipboardImageRules.sha256Hex(data)
        let frames = ClipboardImageRules.frames(id: id1, mime: "image/png", sha256: sha, data: data, chunkSize: 4)
        #expect(frames.count == 4)
        guard case .control(let control) = frames[0] else {
            Issue.record("expected control frame"); return
        }
        #expect(try MessageCodec.decode(control) == .clipImage(id: id1, mime: "image/png", size: 10, sha256: sha))
        #expect(frames[1] == .chunk(transferId: id1, offset: 0, data: Data([0, 1, 2, 3])))
        #expect(frames[2] == .chunk(transferId: id1, offset: 4, data: Data([4, 5, 6, 7])))
        #expect(frames[3] == .chunk(transferId: id1, offset: 8, data: Data([8, 9])))

        // Exact multiple of chunkSize produces no trailing empty chunk.
        let exact = Data((0..<8).map { UInt8($0) })
        let exactFrames = ClipboardImageRules.frames(id: id1, mime: "image/png", sha256: ClipboardImageRules.sha256Hex(exact),
                                                     data: exact, chunkSize: 4)
        #expect(exactFrames.count == 3)
    }

    @Test func receiverReassemblesAndVerifiesSha256() {
        var receiver = ClipboardImageReceiver()
        let bytes = Self.samplePNG()
        let sha = ClipboardImageRules.sha256Hex(bytes)
        let split = bytes.count / 2

        receiver.start(id: id1, mime: "image/png", size: bytes.count, sha256: sha)
        let first = receiver.chunk(transferId: id1, offset: 0, data: Data(bytes.prefix(split)))
        #expect(first.consumed)
        #expect(first.completed == nil)

        // Chunk for another transfer (e.g. concurrent file transfer) is not consumed.
        let other = receiver.chunk(transferId: id2, offset: 0, data: Data([1, 2, 3]))
        #expect(!other.consumed)
        #expect(other.completed == nil)

        let second = receiver.chunk(transferId: id1, offset: UInt64(split), data: Data(bytes.dropFirst(split)))
        #expect(second.consumed)
        #expect(second.completed == ReceivedClipImage(id: id1, mime: "image/png", data: bytes, sha256: sha))

        // After completion, further chunks for that id are ignored.
        let trailing = receiver.chunk(transferId: id1, offset: UInt64(bytes.count), data: Data([0]))
        #expect(!trailing.consumed)
    }

    @Test func receiverDropsHashMismatchOutOfOrderAndOverflow() {
        var receiver = ClipboardImageReceiver()
        let data = Data([1, 2, 3, 4])
        let wrongSha = String(repeating: "0", count: 64)
        receiver.start(id: id1, mime: "image/png", size: 4, sha256: wrongSha)
        let badHash = receiver.chunk(transferId: id1, offset: 0, data: data)
        #expect(badHash.consumed)
        #expect(badHash.completed == nil)

        let goodSha = ClipboardImageRules.sha256Hex(data)
        receiver.start(id: id1, mime: "image/png", size: 4, sha256: goodSha)
        let outOfOrder = receiver.chunk(transferId: id1, offset: 2, data: Data([3, 4]))
        #expect(outOfOrder.consumed)
        #expect(outOfOrder.completed == nil)
        #expect(!receiver.chunk(transferId: id1, offset: 0, data: data).consumed)

        receiver.start(id: id1, mime: "image/png", size: 4, sha256: goodSha)
        let overflow = receiver.chunk(transferId: id1, offset: 0, data: Data([1, 2, 3, 4, 5]))
        #expect(overflow.consumed)
        #expect(overflow.completed == nil)
    }

    @Test func receiverIgnoresUnsupportedMimeAndOversize() {
        var receiver = ClipboardImageReceiver()
        let data = Data([1, 2, 3])
        let sha = ClipboardImageRules.sha256Hex(data)
        receiver.start(id: id1, mime: "image/gif", size: 3, sha256: sha)
        #expect(!receiver.chunk(transferId: id1, offset: 0, data: data).consumed)

        receiver.start(id: id1, mime: "image/png", size: ClipboardImageRules.maxImageBytes + 1, sha256: sha)
        #expect(!receiver.chunk(transferId: id1, offset: 0, data: data).consumed)
    }

    @Test func newerClipImageSupersedesInProgressOne() {
        var receiver = ClipboardImageReceiver()
        let second = Data([9, 8, 7])
        let sha2 = ClipboardImageRules.sha256Hex(second)
        receiver.start(id: id1, mime: "image/png", size: 10, sha256: String(repeating: "a", count: 64))
        _ = receiver.chunk(transferId: id1, offset: 0, data: Data([1, 2]))

        receiver.start(id: id2, mime: "image/jpeg", size: 3, sha256: sha2)
        #expect(!receiver.chunk(transferId: id1, offset: 2, data: Data([3, 4])).consumed)
        let done = receiver.chunk(transferId: id2, offset: 0, data: second)
        #expect(done.consumed)
        #expect(done.completed == ReceivedClipImage(id: id2, mime: "image/jpeg", data: second, sha256: sha2))
    }

    @Test func convertsTiffToValidPNG() {
        let png = ClipboardImageRules.convertToPNG(Self.sampleTIFF())
        #expect(png != nil)
        #expect(png?.starts(with: [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]) == true)
    }
}
