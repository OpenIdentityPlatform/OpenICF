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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;

import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.apache.sshd.common.digest.BuiltinDigests;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.common.signature.BuiltinSignatures;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.command.AbstractCommandSupport;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.identityconnectors.common.security.GuardedString;
import org.identityconnectors.framework.common.exceptions.ConfigurationException;
import org.identityconnectors.framework.common.exceptions.ConnectorException;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

public class SSHHostKeyTests {

    private static final String HOST = "127.0.0.1";
    private static final String USER = "connector";
    private static final String PASSWORD = "test-pässwörd-密";

    @DataProvider
    public Object[][] connectionPaths() {
        Consumer<SSHConfiguration> connection = SSHConnection::new;
        Consumer<SSHConfiguration> configurationConnection = SSHConfiguration::createSSHConnection;
        return new Object[][] {
            {"PASSWORD", connection},
            {"PUBKEY", connection},
            {"PASSWORD", configurationConnection}
        };
    }

    @Test(dataProvider = "connectionPaths")
    public void connectionsRequireReadableKnownHosts(String authenticationType,
            Consumer<SSHConfiguration> connect) throws IOException {
        Path directory = Files.createTempDirectory("openicf-ssh-keys");
        Path knownHosts = directory.resolve("missing-known-hosts");
        try {
            SSHConfiguration configuration = new SSHConfiguration();
            configuration.setAuthenticationType(authenticationType);
            configuration.setPassword(new GuardedString(new char[0]));
            configuration.setKnownHostsFile(knownHosts.toString());
            // Leave the host unset so this test cannot open a network connection.
            ConfigurationException failure = expectThrows(ConfigurationException.class,
                    () -> connect.accept(configuration));
            assertEquals(failure.getMessage(), "Cannot load SSH known_hosts file " + knownHosts);
        } finally {
            Files.delete(directory);
        }
    }

    @DataProvider
    public Object[][] hostKeyAlgorithms() throws Exception {
        KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(2048);
        KeyPairGenerator ed25519 = KeyPairGenerator.getInstance("Ed25519", new BouncyCastleProvider());
        return new Object[][] {
            {generateEcHostKey(), BuiltinSignatures.nistp256},
            {rsa.generateKeyPair(), BuiltinSignatures.rsaSHA256},
            {ed25519.generateKeyPair(), BuiltinSignatures.ed25519}
        };
    }

    @Test(dataProvider = "hostKeyAlgorithms")
    public void connectorConnectsUsingConfiguredKnownHosts(KeyPair hostKey, BuiltinSignatures signature)
            throws Exception {
        Path directory = Files.createTempDirectory("openicf-ssh-keys");
        Path knownHosts = directory.resolve("trusted-servers");
        try (SshServer server = SshServer.setUpDefaultServer()) {
            startServer(server, hostKey, signature, PASSWORD);
            writeKnownHost(knownHosts, server, hostKey);

            SSHConnector connector = new SSHConnector();
            connector.init(configuration(server, knownHosts));
            try {
                connector.checkAlive();
            } finally {
                connector.dispose();
            }
        } finally {
            Files.deleteIfExists(knownHosts);
            Files.delete(directory);
        }
    }

    @Test
    public void configurationConnectsWithMultibytePassword() throws Exception {
        assertConfigurationConnects(PASSWORD, PASSWORD);
    }

    @Test
    public void configurationReplacesUnpairedSurrogateLikeJSch() throws Exception {
        assertConfigurationConnects(PASSWORD + "\uD800", PASSWORD + "?");
    }

    private static void assertConfigurationConnects(String password, String expectedPassword) throws Exception {
        KeyPair hostKey = generateEcHostKey();
        Path knownHosts = Files.createTempFile("openicf-ssh-known-hosts", ".txt");
        try (SshServer server = SshServer.setUpDefaultServer()) {
            startServer(server, hostKey, BuiltinSignatures.nistp256, expectedPassword);
            writeKnownHost(knownHosts, server, hostKey);
            SSHConfiguration configuration = configuration(server, knownHosts);
            // The Groovy entry point passes the timeout to JSch in milliseconds.
            configuration.setConnectionTimeout(5000);
            configuration.setPassword(new GuardedString(password.toCharArray()));

            SSHConnection connection = configuration.createSSHConnection();
            try {
                assertTrue(connection.getSession().isConnected());
                assertTrue(connection.getChannel().isConnected());
                assertNotNull(connection.getExpect());
            } finally {
                connection.dispose();
            }
            assertFalse(connection.getChannel().isConnected());
            assertFalse(connection.getSession().isConnected());
        } finally {
            Files.deleteIfExists(knownHosts);
        }
    }

    @Test
    public void rejectedHostKeyReportsPresentedTypeAndFingerprint() throws Exception {
        KeyPair hostKey = generateEcHostKey();
        Path knownHosts = Files.createTempFile("openicf-ssh-known-hosts", ".txt");
        try (SshServer server = SshServer.setUpDefaultServer()) {
            startServer(server, hostKey, BuiltinSignatures.nistp256, PASSWORD);

            ConnectorException failure = expectThrows(ConnectorException.class,
                    () -> new SSHConnection(configuration(server, knownHosts)));
            String message = failure.getMessage();
            assertTrue(message.contains("ecdsa-sha2-nistp256"), message);
            assertTrue(message.contains(KeyUtils.getFingerPrint(BuiltinDigests.sha256, hostKey.getPublic())), message);
        } finally {
            Files.delete(knownHosts);
        }
    }

    @Test
    public void sessionUsesStrictCheckingAndConfiguredHostKeys() throws IOException, JSchException {
        String host = "ssh.example.test";
        byte[] trustedKey = generateHostKey();
        HostKey entry = new HostKey(host, trustedKey);
        Path knownHosts = Files.createTempFile("openicf-ssh-known-hosts", ".txt");
        try {
            Files.write(knownHosts, Collections.singletonList(host + " " + entry.getType() + " " + entry.getKey()),
                    StandardCharsets.US_ASCII);
            SSHConfiguration configuration = new SSHConfiguration();
            configuration.setKnownHostsFile(knownHosts.toString());

            Session session = SSHConnection.createSession(new JSch(), "connector", host, 22,
                    configuration.getKnownHostsFile());
            HostKeyRepository keys = session.getHostKeyRepository();

            assertEquals(session.getConfig("StrictHostKeyChecking"), "yes");
            assertEquals(keys.check(host, trustedKey), HostKeyRepository.OK);
            assertEquals(keys.check(host, generateHostKey()), HostKeyRepository.CHANGED);
            assertEquals(keys.check("other.example.test", trustedKey), HostKeyRepository.NOT_INCLUDED);
        } finally {
            Files.delete(knownHosts);
        }
    }

    private static void startServer(SshServer server, KeyPair hostKey, BuiltinSignatures signature,
            String expectedPassword) throws IOException {
        server.setHost(HOST);
        server.setPort(0);
        server.setKeyPairProvider(KeyPairProvider.wrap(hostKey));
        server.setSignatureFactories(List.of(signature));
        server.setPasswordAuthenticator((name, secret, session) ->
                USER.equals(name) && expectedPassword.equals(secret));
        server.setShellFactory(channel -> new AbstractCommandSupport("test-shell", null) {
            @Override
            public void run() {
                // The connector only needs an open shell channel for this test.
            }
        });
        server.start();
    }

    private static void writeKnownHost(Path knownHosts, SshServer server, KeyPair hostKey) throws IOException {
        // Only this file contains the freshly generated host key.
        Files.writeString(knownHosts, "[" + HOST + "]:" + server.getPort() + " "
                + PublicKeyEntry.toString(hostKey.getPublic()) + "\n", StandardCharsets.US_ASCII);
    }

    private static SSHConfiguration configuration(SshServer server, Path knownHosts) {
        SSHConfiguration configuration = new SSHConfiguration();
        configuration.setHost(HOST);
        configuration.setPort(server.getPort());
        configuration.setUser(USER);
        configuration.setPassword(new GuardedString(PASSWORD.toCharArray()));
        configuration.setScriptRoots(new String[] { knownHosts.getParent().toString() });
        configuration.setEchoOff(false);
        configuration.setConnectionTimeout(5);
        configuration.setKnownHostsFile(knownHosts.toString());
        return configuration;
    }

    private static byte[] generateHostKey() throws JSchException {
        com.jcraft.jsch.KeyPair keyPair = com.jcraft.jsch.KeyPair.genKeyPair(
                new JSch(), com.jcraft.jsch.KeyPair.RSA, 2048);
        try {
            return keyPair.getPublicKeyBlob();
        } finally {
            keyPair.dispose();
        }
    }

    private static KeyPair generateEcHostKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }
}
