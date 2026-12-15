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

package org.forgerock.openicf.connectors.ssh;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import com.jcraft.jsch.ChannelShell;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import org.identityconnectors.common.security.GuardedString;
import org.mockito.MockedConstruction;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SSHConnectionTimeoutTests {

    @DataProvider
    public Object[][] connectionPaths() {
        return new Object[][] {
            {"PASSWORD", false},
            {"PUBKEY", false},
            {"PASSWORD", true}
        };
    }

    @Test(dataProvider = "connectionPaths")
    public void passesMillisecondsToSessionAndShell(String authenticationType, boolean groovy) throws Exception {
        Session session = mock(Session.class);
        ChannelShell shell = mock(ChannelShell.class);
        when(session.openChannel("shell")).thenReturn(shell);
        when(shell.getInputStream()).thenReturn(InputStream.nullInputStream());
        when(shell.getOutputStream()).thenReturn(OutputStream.nullOutputStream());

        Path knownHosts = Files.createTempFile("openicf-ssh-known-hosts", ".txt");
        try (MockedConstruction<JSch> ignored = mockConstruction(JSch.class, (jsch, context) ->
                when(jsch.getSession("user", "ssh.example.test", 22)).thenReturn(session))) {
            SSHConfiguration configuration = new SSHConfiguration();
            configuration.setHost("ssh.example.test");
            configuration.setUser("user");
            configuration.setKnownHostsFile(knownHosts.toString());
            configuration.setScriptRoots(new String[] { knownHosts.getParent().toString() });
            configuration.setAuthenticationType(authenticationType);
            if ("PUBKEY".equals(authenticationType)) {
                configuration.setPrivateKey(new String[] { "test-key" });
                configuration.setPassphrase(new GuardedString(new char[0]));
            } else {
                configuration.setPassword(new GuardedString(new char[0]));
            }
            configuration.setEchoOff(false);
            configuration.setConnectionTimeout(2500);

            if (groovy) {
                configuration.createSSHConnection().dispose();
            } else {
                SSHConnector connector = new SSHConnector();
                connector.init(configuration);
                connector.dispose();
            }

            verify(session).connect(2500);
            verify(shell).connect(2500);
        } finally {
            Files.delete(knownHosts);
        }
    }
}
