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
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import org.identityconnectors.common.IOUtil;
import org.identityconnectors.common.security.SecurityUtil;
import org.testng.annotations.Test;

/**
 * Pins the key checks {@link Main#main(String[])} makes for {@code -run} and
 * {@code -setKey}, end to end.
 *
 * Each case runs {@code Main} in a JVM of its own: {@code -run} initialises
 * logging and starts a server, and {@code -setKey} reports a refusal through
 * {@code System.exit}, neither of which can happen inside the test JVM. A
 * {@code -run} that wrongly accepts its key starts listening and busy-reads
 * EOF from its closed stdin, never seeing the {@code q} that stops it, so the
 * timeout turns that run into a failure. The interactive
 * {@code -setKey} reads both prompts from stdin here, so its refusals are
 * pinned too.
 */
public class MainCommandTests {

    private static final long TIMEOUT_SECONDS = 60;

    private static final String ENV_KEY = "CONNECTORSERVER_KEY";

    private static final class Result {
        final int exitCode;
        final String output;

        Result(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }
    }

    private static Result runMain(String envKey, String... arguments) throws Exception {
        return runMainWithInput("", envKey, arguments);
    }

    private static Result runMainWithInput(String input, String envKey, String... arguments)
            throws Exception {
        List<String> command = new ArrayList<>();
        command.add(new File(System.getProperty("java.home"), "bin/java").getPath());
        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add(Main.class.getName());
        command.addAll(Arrays.asList(arguments));
        File output = File.createTempFile("main", ".out");
        output.deleteOnExit();
        ProcessBuilder builder =
                new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output);
        builder.environment().remove(ENV_KEY);
        if (envKey != null) {
            builder.environment().put(ENV_KEY, envKey);
        }
        Process process = builder.start();
        try (OutputStream stdin = process.getOutputStream()) {
            stdin.write(input.getBytes(StandardCharsets.UTF_8));
        }
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly().waitFor();
            fail("Main " + arguments[0] + " did not exit:\n" + read(output));
        }
        return new Result(process.exitValue(), read(output));
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static File serverProperties(String keyHash) throws IOException {
        Properties properties = new Properties();
        try (ServerSocket socket = new ServerSocket(0)) {
            properties.setProperty("connectorserver.port", String.valueOf(socket.getLocalPort()));
        }
        File bundles = Files.createTempDirectory("bundles").toFile();
        bundles.deleteOnExit();
        properties.setProperty("connectorserver.bundleDir", bundles.getAbsolutePath());
        if (keyHash != null) {
            properties.setProperty("connectorserver.key", keyHash);
        }
        File file = File.createTempFile("connectorserver", ".properties");
        file.deleteOnExit();
        IOUtil.storePropertiesFile(file, properties);
        return file;
    }

    @Test
    public void runRefusesPublishedDefaultKeyFromFile() throws Exception {
        File conf = serverProperties(SecurityUtil.DEFAULT_KEY_HASH);
        Result result = runMain(null, "-run", "-properties", conf.getAbsolutePath());
        assertEquals(result.exitCode, 1, result.output);
        assertTrue(result.output.contains("published default"), result.output);
    }

    @Test
    public void runRefusesPublishedDefaultKeyFromEnvironment() throws Exception {
        File conf = serverProperties(null);
        Result result = runMain("changeit", "-run", "-properties", conf.getAbsolutePath());
        assertEquals(result.exitCode, 1, result.output);
        assertTrue(result.output.contains("published default"), result.output);
    }

    @Test
    public void setKeyRefusesPublishedDefault() throws Exception {
        File conf = serverProperties(null);
        Result result =
                runMain(null, "-setKey", "-key", "changeit", "-properties", conf.getAbsolutePath());
        assertEquals(result.exitCode, 1, result.output);
        assertTrue(result.output.contains("published default"), result.output);
        assertFalse(IOUtil.loadPropertiesFile(conf).containsKey("connectorserver.key"));
    }

    @Test
    public void setKeyStoresRotatedKey() throws Exception {
        File conf = serverProperties(null);
        Result result =
                runMain(null, "-setKey", "-key", "rotated", "-properties", conf.getAbsolutePath());
        assertEquals(result.exitCode, 0, result.output);
        assertEquals(IOUtil.loadPropertiesFile(conf).getProperty("connectorserver.key"),
                SecurityUtil.computeBase64SHA1Hash("rotated".toCharArray()));
    }

    @Test
    public void setKeyRefusesMismatchedKeys() throws Exception {
        File conf = serverProperties(null);
        Result result = runMainWithInput("rotated\nother\n", null, "-setKey", "-properties",
                conf.getAbsolutePath());
        assertEquals(result.exitCode, 1, result.output);
        assertTrue(result.output.contains("Key mismatch"), result.output);
        assertFalse(IOUtil.loadPropertiesFile(conf).containsKey("connectorserver.key"));
    }

    /**
     * The default-key guard must cover a key typed at the prompt as well, not
     * only one given with {@code -key}.
     */
    @Test
    public void setKeyRefusesPublishedDefaultTypedAtThePrompt() throws Exception {
        File conf = serverProperties(null);
        Result result = runMainWithInput("changeit\nchangeit\n", null, "-setKey", "-properties",
                conf.getAbsolutePath());
        assertEquals(result.exitCode, 1, result.output);
        assertTrue(result.output.contains("published default"), result.output);
        assertFalse(IOUtil.loadPropertiesFile(conf).containsKey("connectorserver.key"));
    }

    @Test
    public void setKeyRefusesEmptyKey() throws Exception {
        File conf = serverProperties(null);
        Result result =
                runMainWithInput("\n\n", null, "-setKey", "-properties", conf.getAbsolutePath());
        assertEquals(result.exitCode, 1, result.output);
        assertTrue(result.output.contains("must not be empty"), result.output);
        assertFalse(IOUtil.loadPropertiesFile(conf).containsKey("connectorserver.key"));
    }
}
