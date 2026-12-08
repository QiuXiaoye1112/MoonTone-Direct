import Darwin
import Foundation

struct DiscoveredRoom: Equatable {
    let name: String
    let host: String
    let key: Data

    var label: String { "\(name)  ·  \(host)" }

    static func find(host: String? = nil) throws -> [Self] {
        let fd = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        guard fd >= 0 else { throw AudioFailure("无法打开局域网发现连接。") }
        defer { close(fd) }
        var enabled: Int32 = 1
        guard setsockopt(fd, SOL_SOCKET, SO_BROADCAST, &enabled, socklen_t(MemoryLayout<Int32>.size)) == 0 else {
            throw AudioFailure("无法启用局域网发现。")
        }

        let token = Data((0..<16).map { _ in UInt8.random(in: .min ... .max) })
        let query = Data("MTQ1".utf8) + token
        let response = Data("MTR1".utf8) + token
        let targets: Set<in_addr_t>
        if let host {
            var address = in_addr()
            guard inet_pton(AF_INET, host, &address) == 1 else { throw AudioFailure("请输入有效的 IPv4 地址。") }
            targets = [address.s_addr]
        } else {
            targets = broadcastTargets()
        }
        for target in targets {
            var address = sockaddr_in()
            address.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
            address.sin_family = sa_family_t(AF_INET)
            address.sin_port = UInt16(42820).bigEndian
            address.sin_addr.s_addr = target
            withUnsafePointer(to: &address) { ptr in
                ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { destination in
                    _ = query.withUnsafeBytes {
                        sendto(fd, $0.baseAddress, $0.count, 0, destination, socklen_t(addressLength))
                    }
                }
            }
        }

        var rooms: [String: Self] = [:]
        let deadline = DispatchTime.now().uptimeNanoseconds + 750_000_000
        var pollFD = pollfd(fd: fd, events: Int16(POLLIN), revents: 0)
        var bytes = [UInt8](repeating: 0, count: 149)
        while DispatchTime.now().uptimeNanoseconds < deadline {
            let remaining = deadline - min(deadline, DispatchTime.now().uptimeNanoseconds)
            if poll(&pollFD, 1, Int32((remaining + 999_999) / 1_000_000)) <= 0 { break }
            var source = sockaddr_in()
            var size = socklen_t(addressLength)
            let count = withUnsafeMutablePointer(to: &source) { ptr in
                ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { endpoint in
                    bytes.withUnsafeMutableBytes { recvfrom(fd, $0.baseAddress, $0.count, 0, endpoint, &size) }
                }
            }
            guard (53...148).contains(count), source.sin_port == UInt16(42820).bigEndian,
                  bytes.prefix(20).elementsEqual(response),
                  let name = String(bytes: bytes[52..<count], encoding: .utf8),
                  !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { continue }
            var address = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
            guard inet_ntop(AF_INET, &source.sin_addr, &address, socklen_t(address.count)) != nil else { continue }
            let ip = String(cString: address)
            if let host, ip != host { continue }
            rooms[ip] = Self(name: name, host: ip, key: Data(bytes[20..<52]))
            if host != nil { break }
        }
        return rooms.values.sorted { ($0.name, $0.host) < ($1.name, $1.host) }
    }

    private static let addressLength = MemoryLayout<sockaddr_in>.size

    private static func broadcastTargets() -> Set<in_addr_t> {
        var targets: Set<in_addr_t> = [INADDR_BROADCAST]
        var first: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&first) == 0, let first else { return targets }
        defer { freeifaddrs(first) }
        var entry: UnsafeMutablePointer<ifaddrs>? = first
        while let current = entry?.pointee {
            entry = current.ifa_next
            guard current.ifa_flags & UInt32(IFF_UP | IFF_BROADCAST) == UInt32(IFF_UP | IFF_BROADCAST),
                  let address = current.ifa_addr, address.pointee.sa_family == AF_INET,
                  let mask = current.ifa_netmask else { continue }
            let ip = address.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { $0.pointee.sin_addr.s_addr }
            let subnet = mask.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { $0.pointee.sin_addr.s_addr }
            if subnet != 0 { targets.insert(ip | ~subnet) }
        }
        return targets
    }
}
