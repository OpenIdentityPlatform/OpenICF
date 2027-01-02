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
 * Copyright 2027 3A Systems, LLC.
 */

package org.forgerock.openicf.framework.server;

import static org.testng.Assert.assertThrows;
import static org.testng.Assert.assertTrue;

import org.forgerock.openicf.framework.ConnectorFrameworkFactory;
import org.glassfish.grizzly.ssl.SSLContextConfigurator;
import org.testng.annotations.Test;

public class ConnectorServerTest {

    @Test
    public void publicAddListenerOverloadsValidateAndPreservePorts() throws Exception {
        ConnectorServer server = new ConnectorServer();
        server.setConnectorFrameworkFactory(new ConnectorFrameworkFactory());
        server.init();
        try {
            SSLContextConfigurator tls = new SSLContextConfigurator(false);
            // Inspect the configuration before start() so neither port needs to be available.
            for (int port : new int[] { 1, 65535 }) {
                server.addListener(null, null, port);
                server.addListener(null, null, port, tls);

                String listeners = server.getListeners();
                assertTrue(listeners.contains(":" + port + " - plain]"), listeners);
                assertTrue(listeners.contains(":" + port + " - secure]"), listeners);
            }

            for (int port : new int[] { -1, 0, 65536 }) {
                assertThrows(IllegalArgumentException.class,
                        () -> server.addListener(null, null, port));
                assertThrows(IllegalArgumentException.class,
                        () -> server.addListener(null, null, port, tls));
            }
        } finally {
            server.destroy();
        }
    }
}
