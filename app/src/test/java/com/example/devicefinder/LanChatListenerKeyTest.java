package com.example.devicefinder;

import org.junit.Test;
import static org.junit.Assert.*;

public class LanChatListenerKeyTest {
    @Test public void samePathDifferentRolesHaveIndependentKeys() {
        String path = "ap|ap0|192.168.43.1/24";
        LanChatListenerKey unicast = LanChatListenerKey.unicast(path);
        LanChatListenerKey broadcast = LanChatListenerKey.broadcastIngress(path);

        assertNotEquals(unicast, broadcast);
        assertNotEquals(unicast.hashCode(), broadcast.hashCode());
    }

    @Test public void samePathAndRoleProduceEqualHashKeys() {
        LanChatListenerKey first =
                new LanChatListenerKey("sta|wlan0|192.168.1.8/24",
                        LanChatListenerKey.Role.UNICAST);
        LanChatListenerKey second = LanChatListenerKey.unicast("sta|wlan0|192.168.1.8/24");

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test public void differentPathsWithSameRoleRemainIndependent() {
        LanChatListenerKey sta = LanChatListenerKey.unicast("sta|wlan0|192.168.1.8/24");
        LanChatListenerKey ap = LanChatListenerKey.unicast("ap|wlan2|192.168.210.67/24");

        assertNotEquals(sta, ap);
    }

    @Test public void rejectsMissingPathOrRole() {
        try {
            new LanChatListenerKey(" ", LanChatListenerKey.Role.UNICAST);
            fail("blank path identity must be rejected");
        } catch (IllegalArgumentException expected) { }

        try {
            new LanChatListenerKey("sta|wlan0|192.168.1.8/24", null);
            fail("missing role must be rejected");
        } catch (IllegalArgumentException expected) { }
    }

    @Test public void roleFactoriesAreExplicitAndDiagnostic() {
        LanChatListenerKey key =
                LanChatListenerKey.broadcastIngress("ap|wlan2|192.168.210.67/24");
        assertEquals(LanChatListenerKey.Role.BROADCAST_INGRESS, key.role);
        assertTrue(key.toString().endsWith("#BROADCAST_INGRESS"));
    }
}
