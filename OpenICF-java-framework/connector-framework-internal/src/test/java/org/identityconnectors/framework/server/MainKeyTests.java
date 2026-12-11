/*
 * The contents of this file are subject to the terms of the Common Development and
 * Distribution License (the License). You may not use this file except in compliance with the
 * License.
 *
 * You can obtain a copy of the License at legal/CDDLv1.0.txt. See the License for the
 * specific language governing permission and limitations under the License.
 *
 * When distributing Covered Software, include this CDDL Header Notice in each file and include
 * the License file at legal/CDDLv1.0.txt. If applicable, add the following below the CDDL
 * Header, with the fields enclosed by brackets [] replaced by your own identifying
 * information: "Portions copyright [year] [name of copyright owner]".
 *
 * Copyright 2026 3A Systems, LLC.
 */

package org.identityconnectors.framework.server;

import static org.testng.Assert.assertEquals;

import org.identityconnectors.common.security.SecurityUtil;
import org.identityconnectors.framework.common.exceptions.ConnectorException;
import org.testng.annotations.Test;

/**
 * Pins the startup refusal of a missing, empty or published default connector
 * server key.
 */
public class MainKeyTests {

    private static String hash(String key) {
        return SecurityUtil.computeBase64SHA1Hash(key.toCharArray());
    }

    @Test(expectedExceptions = ConnectorException.class,
            expectedExceptionsMessageRegExp = ".*published default.*")
    public void refusesPublishedDefaultKeyFromFile() {
        Main.resolveKeyHash(SecurityUtil.DEFAULT_KEY_HASH, null);
    }

    /**
     * The interactive /setKey of 2.0.4 and earlier stored this hash when both
     * prompts were left empty, and any client sending an empty key matches it.
     */
    @Test(expectedExceptions = ConnectorException.class,
            expectedExceptionsMessageRegExp = ".*published default or empty.*")
    public void refusesEmptyKeyFromFile() {
        Main.resolveKeyHash(SecurityUtil.EMPTY_KEY_HASH, null);
    }

    @Test(expectedExceptions = ConnectorException.class,
            expectedExceptionsMessageRegExp = ".*published default.*")
    public void refusesPublishedDefaultKeyFromEnvironment() {
        Main.resolveKeyHash(null, "changeit");
    }

    /**
     * The file wins over the environment, so a new key in the environment does
     * not rescue a file that still carries the old one.
     */
    @Test(expectedExceptions = ConnectorException.class,
            expectedExceptionsMessageRegExp = ".*published default.*remove connectorserver\\.key.*")
    public void refusesPublishedDefaultKeyFromFileDespiteEnvironment() {
        Main.resolveKeyHash(SecurityUtil.DEFAULT_KEY_HASH, "rotated");
    }

    @Test(expectedExceptions = ConnectorException.class,
            expectedExceptionsMessageRegExp = ".*missing connectorserver\\.key.*")
    public void refusesMissingKey() {
        Main.resolveKeyHash(null, null);
    }

    @Test(expectedExceptions = ConnectorException.class,
            expectedExceptionsMessageRegExp = ".*missing connectorserver\\.key.*")
    public void refusesBlankKey() {
        Main.resolveKeyHash(" ", " ");
    }

    @Test
    public void keepsRotatedKeyFromFile() {
        assertEquals(Main.resolveKeyHash(hash("rotated"), null), hash("rotated"));
    }

    @Test
    public void hashesKeyFromEnvironment() {
        assertEquals(Main.resolveKeyHash(null, "rotated"), hash("rotated"));
    }

    @Test
    public void prefersFileOverEnvironment() {
        assertEquals(Main.resolveKeyHash(hash("from-file"), "from-env"), hash("from-file"));
    }
}
