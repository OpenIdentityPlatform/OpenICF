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

package org.identityconnectors.common.security;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

import org.testng.annotations.Test;

public class SecurityUtilTests {

    /**
     * The connector server rejects this hash on startup, so it has to stay the
     * hash of the key that used to ship in ConnectorServer.properties. If the
     * two ever drift apart the guard silently stops matching the key it is
     * meant to catch.
     */
    @Test
    public void defaultKeyHashIsTheHashOfTheShippedKey() {
        assertEquals(SecurityUtil.DEFAULT_KEY_HASH, SecurityUtil
                .computeBase64SHA1Hash("changeit".toCharArray()));
    }

    /**
     * Same drift guard for the hash the old interactive /setKey stored when
     * both prompts were left empty.
     */
    @Test
    public void emptyKeyHashIsTheHashOfTheEmptyKey() {
        assertEquals(SecurityUtil.EMPTY_KEY_HASH, SecurityUtil.computeBase64SHA1Hash(new char[0]));
    }

    @Test
    public void isDefaultKeyHashRecognisesTheShippedKey() {
        assertTrue(SecurityUtil.isDefaultKeyHash(SecurityUtil.DEFAULT_KEY_HASH));
    }

    @Test
    public void isDefaultKeyHashRecognisesTheEmptyKey() {
        assertTrue(SecurityUtil.isDefaultKeyHash(SecurityUtil.EMPTY_KEY_HASH));
    }

    @Test
    public void isDefaultKeyHashAcceptsARotatedKey() {
        assertFalse(SecurityUtil.isDefaultKeyHash(SecurityUtil
                .computeBase64SHA1Hash("not-the-default".toCharArray())));
    }

    @Test
    public void isDefaultKeyHashHandlesAnAbsentKey() {
        assertFalse(SecurityUtil.isDefaultKeyHash(null));
    }
}
