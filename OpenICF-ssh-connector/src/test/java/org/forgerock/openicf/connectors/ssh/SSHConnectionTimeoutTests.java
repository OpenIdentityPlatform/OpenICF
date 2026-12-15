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
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import expect4j.Expect4j;
import org.identityconnectors.common.security.GuardedString;
import org.identityconnectors.framework.common.exceptions.ConnectorException;
import org.mockito.MockedConstruction;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.expectThrows;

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
        ConnectionFixture fixture = new ConnectionFixture(authenticationType, groovy);
        fixture.configuration.setConnectionTimeout(2500);
        fixture.connect().close();
        verify(fixture.session).connect(2500);
        verify(fixture.shell).connect(2500);
    }

    @Test(dataProvider = "connectionPaths")
    public void defaultsToFiveSecondsForSessionAndShell(String authenticationType, boolean groovy) throws Exception {
        ConnectionFixture fixture = new ConnectionFixture(authenticationType, groovy);
        fixture.connect().close();
        verify(fixture.session).connect(5000);
        verify(fixture.shell).connect(5000);
    }

    @Test(dataProvider = "connectionPaths")
    public void releasesResourcesOnShellTimeout(String authenticationType, boolean groovy) throws Exception {
        ConnectionFixture fixture = new ConnectionFixture(authenticationType, groovy);
        fixture.configuration.setConnectionTimeout(2500);
        JSchException timeout = new JSchException("shell timeout");
        doThrow(timeout).when(fixture.shell).connect(2500);

        try (MockedConstruction<Expect4j> expects = mockConstruction(Expect4j.class)) {
            ConnectorException failure = expectThrows(ConnectorException.class, fixture::connect);
            assertSame(failure.getCause(), timeout);
            verify(fixture.session).connect(2500);
            verify(fixture.session).disconnect();
            verify(fixture.shell).disconnect();
            verify(expects.constructed().get(0)).close();
        }
    }

    @Test(dataProvider = "connectionPaths")
    public void disconnectsSessionIfOpeningChannelFails(String authenticationType, boolean groovy) throws Exception {
        ConnectionFixture fixture = new ConnectionFixture(authenticationType, groovy);
        JSchException error = new JSchException("cannot open channel");
        when(fixture.session.openChannel("shell")).thenThrow(error);

        ConnectorException failure = expectThrows(ConnectorException.class, fixture::connect);
        assertSame(failure.getCause(), error);
        verify(fixture.session).disconnect();
    }

    @Test(dataProvider = "connectionPaths")
    public void preservesFailureAndContinuesCleanup(String authenticationType, boolean groovy) throws Exception {
        ConnectionFixture fixture = new ConnectionFixture(authenticationType, groovy);
        JSchException timeout = new JSchException("shell timeout");
        doThrow(timeout).when(fixture.shell).connect(5000);
        IllegalStateException closeError = new IllegalStateException("closing Expect4j");
        IllegalStateException disconnectError = new IllegalStateException("disconnecting shell");
        doThrow(disconnectError).when(fixture.shell).disconnect();

        try (MockedConstruction<Expect4j> ignored = mockConstruction(Expect4j.class,
                (expect, context) -> doThrow(closeError).when(expect).close())) {
            ConnectorException failure = expectThrows(ConnectorException.class, fixture::connect);
            assertSame(failure.getCause(), timeout);
            verify(fixture.session).disconnect();
            assertEquals(timeout.getSuppressed(), new Throwable[] { closeError, disconnectError });
        }
    }

    @Test(dataProvider = "connectionPaths")
    public void disconnectsIfCustomizerFails(String authenticationType, boolean groovy) throws Exception {
        IllegalStateException error = new IllegalStateException("customizer failed");
        SSHConfiguration configuration = new SSHConfiguration() {
            @Override
            protected Object callOnCreateConnection(Object... args) {
                throw error;
            }
        };
        ConnectionFixture fixture = new ConnectionFixture(authenticationType, groovy, configuration);
        assertSame(expectThrows(IllegalStateException.class, fixture::connect), error);
        verify(fixture.shell).disconnect();
        verify(fixture.session).disconnect();
    }

    @Test
    public void preservesCloseHookFailureAndReleasesResources() throws Exception {
        IllegalStateException hookError = new IllegalStateException("close hook failed");
        SSHConfiguration configuration = new SSHConfiguration() {
            @Override
            protected Object callOnCloseConnection(Object... args) {
                throw hookError;
            }
        };
        ConnectionFixture fixture = new ConnectionFixture("PASSWORD", false, configuration);
        IllegalStateException expectError = new IllegalStateException("closing Expect4j");
        IllegalStateException shellError = new IllegalStateException("disconnecting shell");
        IllegalStateException sessionError = new IllegalStateException("disconnecting session");
        try (MockedConstruction<Expect4j> expects = mockConstruction(Expect4j.class)) {
            AutoCloseable connection = fixture.connect();
            Expect4j expect = expects.constructed().get(0);
            doThrow(expectError).when(expect).close();
            doThrow(shellError).when(fixture.shell).disconnect();
            doThrow(sessionError).when(fixture.session).disconnect();

            assertSame(expectThrows(IllegalStateException.class, connection::close), hookError);
            verify(expect).close();
            verify(fixture.shell).disconnect();
            verify(fixture.session).disconnect();
            assertEquals(hookError.getSuppressed(), new Throwable[] { expectError, shellError, sessionError });
        }
    }

    @Test
    public void disposalContinuesAfterShellDisconnectFails() throws Exception {
        ConnectionFixture fixture = new ConnectionFixture("PASSWORD", false);
        IllegalStateException error = new IllegalStateException("disconnecting shell");
        doThrow(error).when(fixture.shell).disconnect();

        AutoCloseable connection = fixture.connect();
        assertSame(expectThrows(IllegalStateException.class, connection::close), error);
        verify(fixture.session).disconnect();
    }

    private static final class ConnectionFixture {
        final Session session = mock(Session.class);
        final ChannelShell shell = mock(ChannelShell.class);
        final SSHConfiguration configuration;
        final boolean groovy;

        ConnectionFixture(String authenticationType, boolean groovy) throws Exception {
            this(authenticationType, groovy, new SSHConfiguration());
        }

        ConnectionFixture(String authenticationType, boolean groovy, SSHConfiguration configuration) throws Exception {
            this.groovy = groovy;
            this.configuration = configuration;
            when(session.openChannel("shell")).thenReturn(shell);
            when(shell.getInputStream()).thenReturn(InputStream.nullInputStream());
            when(shell.getOutputStream()).thenReturn(OutputStream.nullOutputStream());
            configuration.setHost("ssh.example.test");
            configuration.setUser("user");
            configuration.setAuthenticationType(authenticationType);
            if ("PUBKEY".equals(authenticationType)) {
                configuration.setPrivateKey(new String[] { "test-key" });
                configuration.setPassphrase(new GuardedString(new char[0]));
            } else {
                configuration.setPassword(new GuardedString(new char[0]));
            }
            configuration.setEchoOff(false);
        }

        AutoCloseable connect() throws Exception {
            Path knownHosts = Files.createTempFile("openicf-ssh-known-hosts", ".txt");
            try (MockedConstruction<JSch> ignored = mockConstruction(JSch.class, (jsch, context) ->
                    when(jsch.getSession("user", "ssh.example.test", 22)).thenReturn(session))) {
                configuration.setKnownHostsFile(knownHosts.toString());
                configuration.setScriptRoots(new String[] { knownHosts.getParent().toString() });
                if (groovy) {
                    return configuration.createSSHConnection()::dispose;
                }
                SSHConnector connector = new SSHConnector();
                connector.init(configuration);
                return connector::dispose;
            } finally {
                Files.delete(knownHosts);
            }
        }
    }
}
