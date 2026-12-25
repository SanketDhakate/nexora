package com.infralio.platform.common;

import static org.junit.jupiter.api.Assertions.*;

import java.net.InetAddress;
import org.junit.jupiter.api.Test;

class HostGuardTest {
    private static boolean internal(String ip) throws Exception { return HostGuard.isInternal(InetAddress.getByName(ip)); }

    @Test
    void blocksLoopbackPrivateLinkLocalAndMetadata() throws Exception {
        for (String ip : new String[]{"127.0.0.1", "10.1.2.3", "172.16.0.1", "172.31.255.255", "192.168.1.1", "169.254.169.254", "100.64.0.1", "0.0.0.0", "::1", "fd00::1", "fe80::1"})
            assertTrue(internal(ip), ip + " should be blocked");
    }

    @Test
    void allowsPublicAddresses() throws Exception {
        for (String ip : new String[]{"8.8.8.8", "1.1.1.1", "93.184.216.34", "172.32.0.1", "2606:4700:4700::1111"})
            assertFalse(internal(ip), ip + " should be allowed");
    }
}
