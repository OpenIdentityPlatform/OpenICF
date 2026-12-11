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
package org.forgerock.openicf.connectors.kerberos;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.testng.annotations.Test;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;

public class KadminCommandIT {

    private static final String REALM = "EXAMPLE.TEST";

    @Test
    public void preservesPrincipalAndTicketLifetime() throws IOException, InterruptedException {
        Path sbin = Path.of(System.getProperty("kerberos.sbin")).toAbsolutePath();
        String kadmin = sbin.resolve("kadmin.local").toString();
        String adminPrincipal = "admin@" + REALM;
        String principal = "O'Brien \"QA\"@" + REALM;
        Path realmDir = Files.createTempDirectory("openicf-kerberos-");
        try {
            Files.writeString(realmDir.resolve("krb5.conf"),
                    "[libdefaults]\n default_realm = " + REALM + "\n dns_lookup_kdc = false\n"
                            + " dns_lookup_realm = false\n");
            Files.writeString(realmDir.resolve("kdc.conf"),
                    "[realms]\n " + REALM + " = {\n  database_name = " + realmDir.resolve("principal")
                            + "\n  key_stash_file = " + realmDir.resolve("stash")
                            + "\n  max_life = 10h\n }\n");
            run(realmDir, sbin.resolve("kdb5_util").toString(),
                    "-r", REALM, "-P", "test-master-password", "create", "-s");

            // Pass the executable path separately so it can contain spaces.
            String create = KadminCommand.build("exec \"$1\"", adminPrincipal, "addprinc",
                    "-maxlife", "2 days", principal);
            String password = "test-principal-password";
            runWithInput(realmDir, password + "\n" + password + "\n", "/bin/sh", "-c", create, "kadmin", kadmin);

            // Read the stored values directly, independently of the command builder.
            List<String> details = run(realmDir, kadmin, "-r", REALM, "-p", adminPrincipal, "getprinc", principal)
                    .lines().collect(Collectors.toList());
            assertTrue(details.contains("Principal: " + principal), "Expected principal: " + details);
            assertTrue(details.contains("Maximum ticket life: 2 days 00:00:00"),
                    "Expected two-day ticket lifetime: " + details);
        } finally {
            try (Stream<Path> paths = Files.walk(realmDir)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) {
                    Files.delete(path);
                }
            }
        }
    }

    private static String run(Path realmDir, String... command) throws IOException, InterruptedException {
        return runWithInput(realmDir, "", command);
    }

    private static String runWithInput(Path realmDir, String input, String... command)
            throws IOException, InterruptedException {
        Path output = realmDir.resolve("command.log");
        ProcessBuilder builder = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(output.toFile());
        Map<String, String> environment = builder.environment();
        environment.put("KRB5_CONFIG", realmDir.resolve("krb5.conf").toString());
        environment.put("KRB5_KDC_PROFILE", realmDir.resolve("kdc.conf").toString());
        environment.put("KRB5CCNAME", "FILE:" + realmDir.resolve("ccache"));
        environment.put("LC_ALL", "C");
        Process process = builder.start();
        try {
            try (OutputStream stdin = process.getOutputStream()) {
                stdin.write(input.getBytes(StandardCharsets.UTF_8));
            }
            assertTrue(process.waitFor(15, TimeUnit.SECONDS), command[0] + " timed out");
            String details = Files.readString(output);
            assertEquals(process.exitValue(), 0, details);
            return details;
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().waitFor();
            }
        }
    }
}
