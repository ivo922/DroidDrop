import DroidDropKit
import Foundation

setvbuf(stdout, nil, _IOLBF, 0)

/// Each stdout line is one protocol event, so embedded newlines would split it.
func emit(_ line: String) {
    print(line.replacingOccurrences(of: "\n", with: " "))
}

func fail(_ error: Any) -> Never {
    emit("ERROR \(error)")
    exit(1)
}

func usage() -> Never {
    FileHandle.standardError.write(Data("usage: droiddrop-server [--port N] [--state DIR] [--host IP[,IP...]] [--advertise] [--downloads DIR]\n".utf8))
    exit(2)
}

var port: UInt16 = 47321
var stateDirectory = FileManager.default.temporaryDirectory.appending(path: "droiddrop-server")
var hosts = ["127.0.0.1"]
var advertise = false
var downloadsDirectory: URL?

var arguments = CommandLine.arguments.dropFirst()
while let argument = arguments.popFirst() {
    switch argument {
    case "--port":
        guard let value = arguments.popFirst().flatMap({ UInt16($0) }) else { usage() }
        port = value
    case "--state":
        guard let value = arguments.popFirst(), !value.isEmpty else { usage() }
        stateDirectory = URL(fileURLWithPath: value)
    case "--host":
        guard let value = arguments.popFirst() else { usage() }
        let list = value.split(separator: ",", omittingEmptySubsequences: false).map(String.init)
        guard list.allSatisfy(PairURI.isIPv4) else { usage() }
        hosts = list
    case "--advertise":
        advertise = true
    case "--downloads":
        guard let value = arguments.popFirst(), !value.isEmpty else { usage() }
        downloadsDirectory = URL(fileURLWithPath: value)
    default:
        usage()
    }
}

let identity: Identity
let peers: PeerStore
do {
    identity = try IdentityStore(directory: stateDirectory).loadOrCreate(commonName: "DroidDrop Test Server")
    peers = try PeerStore(url: stateDirectory.appending(path: "peers.json"))
} catch {
    fail(error)
}

let server = DroidDropServer(
    identity: identity,
    peers: peers,
    configuration: .init(name: "droiddrop-server", port: port, advertise: advertise)
)
let transfers = FileTransfers(
    server: server,
    partials: PartialStore(directory: stateDirectory.appending(path: "partials")),
    destination: downloadsDirectory ?? stateDirectory.appending(path: "downloads")
)
let clipImages = ClipboardImageInbox()
var clipPeerNames: [Data: String] = [:]
let transfersOnSessionEnded = server.onSessionEnded
let transfersOnChunk = server.onChunk
server.onSessionEnded = { fingerprint in
    clipImages.reset(fingerprint: fingerprint)
    clipPeerNames.removeValue(forKey: fingerprint)
    transfersOnSessionEnded?(fingerprint)
}
server.onChunk = { fingerprint, transferId, offset, data in
    let result = clipImages.chunk(from: fingerprint, transferId: transferId, offset: offset, data: data)
    if result.consumed {
        if let image = result.completed {
            let name = clipPeerNames[fingerprint] ?? "unknown"
            emit("CLIP_IMAGE \(name) \(image.mime) \(image.data.count) \(image.sha256)")
        }
        return
    }
    transfersOnChunk?(fingerprint, transferId, offset, data)
}
transfers.onOutcome = { _, outcome in
    switch outcome {
    case .received(_, let url):
        emit("FILE_RECEIVED \(url.path)")
    case .sent(let name):
        emit("FILE_SENT \(name)")
    case .failed(let direction, let name, let reason):
        emit("FILE_FAILED \(direction == .incoming ? "in" : "out") \(name) \(reason)")
    }
}
// Batch files report through their summary, not onOutcome: BATCH_SUMMARY <in|out> <count> <done> <failed> <saved paths...>
transfers.onBatchSummary = { _, summary in
    let direction = summary.direction == .incoming ? "in" : "out"
    let paths = summary.files.map(\.path).joined(separator: " ")
    emit("BATCH_SUMMARY \(direction) \(summary.count) \(summary.done) \(summary.failures.count) \(paths)")
}
server.onPeerPaired = { emit("PAIRED \($0.name) \(Base64URL.encode($0.fingerprint))") }
server.onConnectedPeersChanged = { emit("CONNECTED \($0.map(\.name).joined(separator: ","))") }
server.onMessage = { peer, message in
    let json = (try? MessageCodec.encode(message)).map { String(decoding: $0, as: UTF8.self) } ?? "?"
    emit("MESSAGE \(peer.name) \(json)")
    if case let .clipImage(id, mime, size, sha256) = message {
        clipPeerNames[peer.fingerprint] = peer.name
        clipImages.start(from: peer.fingerprint, id: id, mime: mime, size: size, sha256: sha256)
        return
    }
    transfers.receive(message, from: peer.fingerprint)
}

/// Confined to the main queue.
var listening = false

func printPairURI() {
    guard listening else { return emit("ERROR not listening yet") }
    emit("PAIR_URI \(server.openPairingWindow(hosts: hosts).string)")
}

server.start { result in
    switch result {
    case .success(let port):
        emit("LISTENING \(port)")
        DispatchQueue.main.async {
            listening = true
            printPairURI()
        }
    case .failure(let error):
        fail(error)
    }
}

Thread.detachNewThread {
    while let line = readLine() {
        let parts = line.split(separator: " ", maxSplits: 2).map(String.init)
        // send-file takes several paths; paths are single-space separated and may not contain spaces.
        let words = line.split(separator: " ").map(String.init)
        switch parts.first {
        case "pair" where parts.count == 1:
            DispatchQueue.main.async(execute: printPairURI)
        case "send" where parts.count == 3:
            guard let fingerprint = Base64URL.decode32(parts[1]) else {
                emit("ERROR bad fingerprint")
                continue
            }
            let message: Message
            do {
                message = try MessageCodec.decode(Data(parts[2].utf8))
            } catch {
                emit("ERROR bad message: \(error)")
                continue
            }
            if case .unknown(let type) = message {
                emit("ERROR cannot send unknown message type \(type)")
                continue
            }
            guard server.connectedPeers().contains(where: { $0.fingerprint == fingerprint }) else {
                emit("ERROR peer not connected")
                continue
            }
            server.send(message, to: fingerprint)
        case "send-file" where words.count >= 3:
            guard let fingerprint = Base64URL.decode32(words[1]) else {
                emit("ERROR bad fingerprint")
                continue
            }
            guard server.connectedPeers().contains(where: { $0.fingerprint == fingerprint }) else {
                emit("ERROR peer not connected")
                continue
            }
            transfers.send(words.dropFirst(2).map { URL(fileURLWithPath: $0) }, to: fingerprint)
        case "send-clip-image" where words.count == 4:
            guard let fingerprint = Base64URL.decode32(words[1]) else {
                emit("ERROR bad fingerprint")
                continue
            }
            let mime = words[2]
            guard let data = try? Data(contentsOf: URL(fileURLWithPath: words[3])) else {
                emit("ERROR unreadable image")
                continue
            }
            guard ClipboardImageRules.acceptIncoming(mime: mime, size: data.count) else {
                emit("ERROR unsupported or oversized image")
                continue
            }
            guard server.connectedPeers().contains(where: { $0.fingerprint == fingerprint }) else {
                emit("ERROR peer not connected")
                continue
            }
            let id = UUID().uuidString.lowercased()
            let sha = ClipboardImageRules.sha256Hex(data)
            server.send(ClipboardImageRules.frames(id: id, mime: mime, sha256: sha, data: data), to: fingerprint)
        default:
            emit("ERROR unknown command")
        }
    }
}

dispatchMain()
