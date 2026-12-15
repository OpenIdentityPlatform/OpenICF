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
 * Copyright 2016 ForgeRock AS.
 * Portions Copyright 2026 3A Systems, LLC.
 */

package org.forgerock.openicf.connectors.ssh;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

import com.jcraft.jsch.ChannelShell;
import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.JSchHostKeyException;
import com.jcraft.jsch.Session;
import expect4j.Expect4j;
import org.identityconnectors.common.StringUtil;
import org.identityconnectors.common.logging.Log;
import org.identityconnectors.common.security.GuardedString;
import org.identityconnectors.common.security.SecurityUtil;
import org.identityconnectors.framework.common.exceptions.ConfigurationException;
import org.identityconnectors.framework.common.exceptions.ConnectorException;

/**
 * Class to represent an SSH Connection
 */
public class SSHConnection {

    protected static enum AuthN {PASSWORD, PUBKEY}

    /**
     * Setup logging for the {@link SSHConnection}.
     */
    private static final Log logger = Log.getLog(SSHConnection.class);

    /**
     * the configuration object from which this connection is created.
     */
    private final SSHConfiguration configuration;

    private Session session;
    private ChannelShell channel;
    private Expect4j expect4j;

    public SSHConnection(SSHConfiguration configuration) {
        this.configuration = configuration;
        try {
            switch (AuthN.valueOf(configuration.getAuthenticationType().toUpperCase())) {
                case PASSWORD:
                    channel = createPasswordConnection(configuration.getHost(), configuration.getPort(),
                            configuration.getUser());
                    break;
                case PUBKEY:
                    channel = createPubKeyConnection(configuration.getHost(), configuration.getPort(),
                            configuration.getUser());
            }
            channel.setPtyType(configuration.getTerminalType());
            expect4j = new Expect4j(channel.getInputStream(), channel.getOutputStream());
            channel.connect(configuration.getConnectionTimeout());

            if (configuration.isEchoOff()) {
                logger.info("Turning Off command echo");
                expect4j.expect(configuration.getPrompt());
                expect4j.send("stty -echo\r");
            }
        } catch (Throwable failure) {
            dispose(failure);
            throw ConnectorException.wrap(failure);
        }
    }

    // The Groovy configuration has already opened and customized this shell.
    SSHConnection(SSHConfiguration configuration, Session session, ChannelShell channel, Expect4j expect4j) {
        this.configuration = configuration;
        this.session = session;
        this.channel = channel;
        this.expect4j = expect4j;
    }

    public Session getSession() {
        return session;
    }

    public ChannelShell getChannel() {
        return channel;
    }

    public Expect4j getExpect() {
        return expect4j;
    }

    public void dispose() {
        dispose(null);
    }

    final void dispose(Throwable failure) {
        Expect4j expect = expect4j;
        expect4j = null;
        closeResources(expect, channel, session, failure);
    }

    // Both entry points can fail before the caller receives a connection to dispose.
    static void closeResources(Expect4j expect, ChannelShell channel, Session session, Throwable cause) {
        Throwable failure = cause;
        if (expect != null) {
            failure = close(failure, expect::close);
        }
        if (channel != null) {
            failure = close(failure, channel::disconnect);
        }
        if (session != null) {
            failure = close(failure, session::disconnect);
        }
        if (cause == null && failure != null) {
            throw ConnectorException.wrap(failure);
        }
    }

    private static Throwable close(Throwable failure, Runnable action) {
        try {
            action.run();
        } catch (Throwable cleanupFailure) {
            if (failure == null) {
                return cleanupFailure;
            }
            if (failure != cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
        }
        return failure;
    }

    static Session createSession(JSch jsch, String user, String host, int port, String knownHostsFile)
            throws JSchException {
        Path knownHosts = StringUtil.isBlank(knownHostsFile)
                ? Paths.get(System.getProperty("user.home"), ".ssh", "known_hosts")
                : Paths.get(knownHostsFile);
        try (InputStream input = Files.newInputStream(knownHosts)) {
            jsch.setKnownHosts(input);
        } catch (IOException | JSchException e) {
            throw new ConfigurationException("Cannot load SSH known_hosts file " + knownHosts, e);
        }

        Session session = jsch.getSession(user, host, port);
        session.setConfig("StrictHostKeyChecking", "yes");
        session.setDaemonThread(true);
        return session;
    }

    static void connect(JSch jsch, Session session, int timeout) throws JSchException {
        try {
            session.connect(timeout);
        } catch (JSchHostKeyException e) {
            HostKey hostKey = session.getHostKey();
            if (hostKey == null) {
                throw e;
            }
            throw new JSchException(e.getMessage() + " (presented " + hostKey.getType() + " host key "
                    + hostKey.getFingerPrint(jsch) + ")", e);
        }
    }

    static void setPassword(Session session, char[] clearChars) {
        CharsetEncoder encoder = StandardCharsets.UTF_8.newEncoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        // Avoid encoder growth leaving partially filled buffers that we cannot clear.
        int capacity = Math.multiplyExact(clearChars.length, (int) encoder.maxBytesPerChar());
        ByteBuffer encoded = ByteBuffer.allocate(capacity);
        byte[] password = null;
        try {
            if (!encoder.encode(CharBuffer.wrap(clearChars), encoded, true).isUnderflow()
                    || !encoder.flush(encoded).isUnderflow()) {
                throw new IllegalStateException("Could not encode the SSH password as UTF-8");
            }
            password = Arrays.copyOf(encoded.array(), encoded.position());
            session.setPassword(password);
        } finally {
            // JSch copies the bytes, so both temporary buffers can be cleared immediately.
            SecurityUtil.clear(password);
            SecurityUtil.clear(encoded.array());
        }
    }

    protected ChannelShell createPasswordConnection(final String host, final int port, final String user) {
        final JSch jsch = new JSch();
        try {
            session = createSession(jsch, user, host, port, configuration.getKnownHostsFile());
            configuration.getPassword().access(new GuardedString.Accessor() {
                @Override
                public void access(char[] clearChars) {
                    try {
                        setPassword(session, clearChars);
                        logger.info("Connecting to {0}:{1}", host, port);
                        connect(jsch, session, configuration.getConnectionTimeout());
                        logger.ok("Connected");
                    } catch (JSchException e) {
                        logger.error("Unable to connect to {0}:{1}: {2}", host, port, e.getMessage());
                        throw ConnectorException.wrap(e);
                    } finally {
                        session.setPassword(new byte[0]);
                    }
                }
            });

            return (ChannelShell) session.openChannel("shell");
        } catch (Exception ex) {
            throw ConnectorException.wrap(ex);
        }
    }

    private ChannelShell createPubKeyConnection(final String host, final int port, final String user) {
        final JSch jsch = new JSch();
        try {
            session = createSession(jsch, user, host, port, configuration.getKnownHostsFile());
            configuration.fetchPrivateKey().access(new GuardedString.Accessor() {
                @Override
                public void access(final char[] privateKey) {
                    configuration.getPassphrase().access(new GuardedString.Accessor() {
                        @Override
                        public void access(final char[] passphrase) {
                            try {
                                jsch.addIdentity("SSHConnector", charsToBytes(privateKey),
                                        null, charsToBytes(passphrase));
                                logger.info("Connecting to {0}:{1}", host, port);
                                connect(jsch, session, configuration.getConnectionTimeout());
                                logger.ok("Connected");
                            } catch (JSchException e) {
                                logger.error("Unable to connect to {0}:{1}: {2}", host, port, e.getMessage());
                                throw ConnectorException.wrap(e);
                            } finally {
                                try {
                                    jsch.removeAllIdentity();
                                } catch (JSchException e) {
                                }
                            }
                        }
                    });
                }
            });

            return (ChannelShell) session.openChannel("shell");
        } catch (Exception e) {
            throw ConnectorException.wrap(e);
        }
    }

    private byte[] charsToBytes(char[] text) {
        byte[] bytes = new byte[text.length];
        for (int i = 0; i < text.length; i++) {
            bytes[i] = (byte) text[i];
        }
        return bytes;
    }
}
