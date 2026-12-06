package com.delta.player.service;

import com.delta.common.net.PublicNetworkAddress;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MediaGatewayAddressTest {
    @Test
    void onlyPublicResponsesAreEligibleForTheConnection() throws Exception {
        var publicAddress = InetAddress.getByAddress(new byte[]{(byte) 185, (byte) 199, 108, (byte) 153});
        var internalAddress = InetAddress.getByAddress(new byte[]{10, 0, 0, 7});
        assertThat(PublicNetworkAddress.requirePublic(List.of(publicAddress))).containsExactly(publicAddress);
        assertThatThrownBy(() -> PublicNetworkAddress.requirePublic(List.of(publicAddress, internalAddress)))
                .isInstanceOf(UnknownHostException.class);
        assertThatThrownBy(() -> PublicNetworkAddress.requirePublic(List.of())).isInstanceOf(UnknownHostException.class);
    }

    @Test
    void localAddressLiteralsAreRejectedWithoutAnHttpRequest() {
        assertThatThrownBy(() -> PublicNetworkAddress.checkLiteral("127.0.0.1")).isInstanceOf(UnknownHostException.class);
        assertThatThrownBy(() -> PublicNetworkAddress.checkLiteral("::1")).isInstanceOf(UnknownHostException.class);
    }
}
