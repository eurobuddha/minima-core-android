package com.eurobuddha.minimacore.main;

import org.junit.Test;

import static org.junit.Assert.*;

/** 2.2.206: PandaMinima asks for 8+ characters when a backup or key-lock password is set ("minima" is too short). */
public class NewPasswordFloorTest {
    @Test public void shortAndDefaultPasswordsAreRefusedWhenSet() {
        assertTrue(ResyncJob.newPasswordTooShort("a"));
        assertTrue(ResyncJob.newPasswordTooShort("minima"));
        assertTrue(ResyncJob.newPasswordTooShort("Abc1234"));
        assertFalse(ResyncJob.newPasswordTooShort("Abc12345"));
        // Unlocking and restoring still take any password the node accepts.
        assertTrue(ResyncJob.validPassword("minima"));
        assertTrue(ResyncJob.validPassword("a"));
    }
}
