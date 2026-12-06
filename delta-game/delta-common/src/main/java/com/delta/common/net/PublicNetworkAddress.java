package com.delta.common.net;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;

/** 出站 HTTP 连接只能直连公开地址；混合解析也拒绝。 */
public final class PublicNetworkAddress {
    private PublicNetworkAddress() {}

    public static void checkLiteral(String host) throws UnknownHostException {
        if (host.indexOf(':') >= 0 || host.matches("[0-9.]+")) resolvePublic(host);
    }

    public static List<InetAddress> resolvePublic(String hostname) throws UnknownHostException {
        return requirePublic(Arrays.asList(InetAddress.getAllByName(hostname)));
    }

    public static List<InetAddress> requirePublic(List<InetAddress> addresses) throws UnknownHostException {
        if (addresses.isEmpty() || addresses.stream().anyMatch(a -> !isPublic(a)))
            throw new UnknownHostException("Media review gateway must use public addresses");
        return List.copyOf(addresses);
    }

    private static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] bytes = address.getAddress();
        int a = Byte.toUnsignedInt(bytes[0]), b = Byte.toUnsignedInt(bytes[1]);
        int c = Byte.toUnsignedInt(bytes[2]), fourth = Byte.toUnsignedInt(bytes[3]);
        if (bytes.length == 4) {
            return a != 0 && a < 224 && !(a == 100 && b >= 64 && b <= 127)
                    && !(a == 192 && b == 0 && (c == 0 || c == 2))
                    && !(a == 192 && b == 88 && c == 99) && !(a == 198 && (b == 18 || b == 19))
                    && !(a == 198 && b == 51 && c == 100) && !(a == 203 && b == 0 && c == 113);
        }
        // Require ordinary IPv6 global unicast; still reject transition, documentation and special allocations.
        return (a & 0xe0) == 0x20 && !(a == 0x20 && b == 0x02)
                && !(a == 0x20 && b == 0x01 && (c < 2 || (c == 0x0d && fourth == 0xb8)))
                && !(a == 0x3f && (b & 0xf0) == 0xf0);
    }
}
