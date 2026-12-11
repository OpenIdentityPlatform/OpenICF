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

import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.lang.GroovyShell;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.forgerock.openicf.misc.scriptedcommon.OperationType;
import org.identityconnectors.common.logging.Log;
import org.identityconnectors.common.security.GuardedString;
import org.identityconnectors.framework.common.exceptions.InvalidAttributeValueException;
import org.identityconnectors.framework.common.objects.AttributeBuilder;
import org.identityconnectors.framework.common.objects.Name;
import org.identityconnectors.framework.common.objects.ObjectClass;
import org.identityconnectors.framework.common.objects.OperationOptionsBuilder;
import org.identityconnectors.framework.common.objects.Uid;
import org.identityconnectors.framework.common.objects.filter.FilterBuilder;
import org.testng.annotations.Test;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.expectThrows;

public class KerberosCommandTests {

    private static final String COMMAND = "/usr/sbin/kadmin.local -p 'admin@EXAMPLE.COM' -q ";
    private static final String PRINCIPAL = "O'Brien@EXAMPLE.COM";
    private static final String QUOTED_PRINCIPAL = "\"O'\"'\"'Brien@EXAMPLE.COM\"";

    @Test
    public void createQuotesPrincipalAndKeepsLifetimeTogether() throws IOException {
        assertEquals(commands("Create", OperationType.CREATE, Map.of(
                "id", "O'Brien",
                "attributes", Set.of(AttributeBuilder.build("maximumTicketLife", "2 days")))),
                List.of(COMMAND + "'addprinc \"-maxlife\" \"2 days\" " + QUOTED_PRINCIPAL + "'"));
    }

    @Test
    public void updateQuotesPrincipalForPasswordChangeAndUnlock() throws IOException {
        assertEquals(commands("Update", OperationType.UPDATE, Map.of(
                "uid", new Uid(PRINCIPAL),
                "attributes", Set.of(AttributeBuilder.buildPassword("sample".toCharArray()),
                        AttributeBuilder.buildLockOut(false)))),
                List.of(COMMAND + "'cpw " + QUOTED_PRINCIPAL + "'",
                        COMMAND + "'modprinc \"-unlock\" " + QUOTED_PRINCIPAL + "'"));
    }

    @Test
    public void deleteQuotesPrincipal() throws IOException {
        assertEquals(commands("Delete", OperationType.DELETE, Map.of("uid", new Uid(PRINCIPAL))),
                List.of(COMMAND + "'delprinc \"-force\" " + QUOTED_PRINCIPAL + "'"));
    }

    @Test
    public void searchQuotesDoubleQuotesInPrincipalForKadmin() throws IOException {
        assertEquals(commands("Search", OperationType.SEARCH, Map.of(
                "filter", FilterBuilder.equalTo(new Name("Team \"A\"@EXAMPLE.COM")))),
                List.of(COMMAND + "'getprinc \"Team \"\"A\"\"@EXAMPLE.COM\"'"));
    }

    @Test
    public void searchPreservesWildcardInFilter() throws IOException {
        assertEquals(commands("Search", OperationType.SEARCH, Map.of(
                "filter", FilterBuilder.startsWith(new Name("Team A")))),
                List.of(COMMAND + "'listprincs \"Team A*\"'"));
    }

    @Test
    public void searchWithoutFilterOmitsPattern() throws IOException {
        assertEquals(commands("Search", OperationType.SEARCH, Map.of()),
                List.of(COMMAND + "'listprincs'"));
    }

    @Test
    public void connectionTestRunsListPolicies() throws IOException {
        assertEquals(commands("Test", OperationType.TEST, Map.of()),
                List.of(COMMAND + "'list_policies'"));
    }

    @Test(expectedExceptions = InvalidAttributeValueException.class)
    public void controlCharactersAreRejectedBeforeSendingTheCommand() throws IOException {
        commands("Delete", OperationType.DELETE, Map.of("uid", new Uid("Team\tA@EXAMPLE.COM")));
    }

    @Test
    public void createRejectsPasswordWithCarriageReturnBeforeUsingTheTerminal() {
        assertPasswordRejected("Create", OperationType.CREATE, "id", "alice", "sample\rpassword");
    }

    @Test
    public void updateRejectsPasswordWithLineFeedBeforeUsingTheTerminal() {
        assertPasswordRejected("Update", OperationType.UPDATE, "uid", new Uid(PRINCIPAL), "sample\npassword");
    }

    @Test
    public void createSendsTheValidatedPasswordAtBothPrompts() throws IOException {
        assertValidatedPasswordSent("Create", OperationType.CREATE, "id", PRINCIPAL);
    }

    @Test
    public void updateSendsTheValidatedPasswordAtBothPrompts() throws IOException {
        assertValidatedPasswordSent("Update", OperationType.UPDATE, "uid", new Uid(PRINCIPAL));
    }

    private void assertValidatedPasswordSent(String script, OperationType operation, String idKey, Object id)
            throws IOException {
        String password = "sample O'Brien \"QA\" $5!";
        GuardedString suppliedPassword = new GuardedString(password.toCharArray());
        List<String> sent = new ArrayList<>();
        Closure<Boolean> promptReady = new Closure<Boolean>(this) {
            public Boolean doCall(int attempts) {
                suppliedPassword.appendChar('.');
                return true;
            }
        };
        Closure<Boolean> expect = new Closure<Boolean>(this) {
            public Boolean doCall(Object... args) {
                if (args.length == 2) {
                    ((Closure<?>) args[1]).call();
                }
                return true;
            }
        };
        Closure<Boolean> sendln = new Closure<Boolean>(this) {
            public Boolean doCall(String text) {
                return sent.add(text);
            }
        };
        commands(script, operation, Map.of(
                idKey, id, "attributes", Set.of(AttributeBuilder.buildPassword(suppliedPassword)),
                "promptReady", promptReady, "expect", expect, "sendln", sendln));
        assertEquals(sent, List.of(password, password));
    }

    private void assertPasswordRejected(
            String script, OperationType operation, String idKey, Object id, String password) {
        Closure<Boolean> unexpected = new Closure<Boolean>(this) {
            public Boolean doCall(Object... ignored) {
                throw new AssertionError("The script used the terminal before validating the password");
            }
        };
        expectThrows(InvalidAttributeValueException.class, () -> commands(script, operation, Map.of(
                idKey, id,
                "attributes", Set.of(AttributeBuilder.buildPassword(password.toCharArray())),
                "promptReady", unexpected, "sudo", unexpected, "sendln", unexpected)));
    }

    private List<String> commands(String script, OperationType operation, Map<String, Object> arguments)
            throws IOException {
        List<String> commands = new ArrayList<>();
        KerberosConfiguration config = new KerberosConfiguration();
        config.setPrompt("prompt");
        config.setCustomConfiguration(
                "kadmin { cmd = '/usr/sbin/kadmin.local'; user = 'admin@EXAMPLE.COM'; default_realm = 'EXAMPLE.COM' }");
        Closure<Boolean> ignore = new Closure<Boolean>(this) {
            public Boolean doCall(Object... ignored) {
                return true;
            }
        };
        Binding binding = new Binding();
        binding.setVariable("operation", operation);
        binding.setVariable("configuration", config);
        binding.setVariable("connection", null);
        binding.setVariable("log", Log.getLog(KerberosCommandTests.class));
        binding.setVariable("objectClass", ObjectClass.ACCOUNT);
        binding.setVariable("options", new OperationOptionsBuilder().build());
        binding.setVariable("filter", null);
        binding.setVariable("handler", ignore);
        binding.setVariable("sudo", new Closure<Boolean>(this) {
            public Boolean doCall(String command) {
                commands.add(command);
                return true;
            }
        });
        for (String name : List.of("promptReady", "expect", "match", "regexp", "timeout", "sendln")) {
            binding.setVariable(name, ignore);
        }
        arguments.forEach(binding::setVariable);

        String name = script + "Kerberos.groovy";
        try (Reader source = new InputStreamReader(getClass().getResourceAsStream("/script/kerberos/" + name),
                StandardCharsets.UTF_8)) {
            new GroovyShell(getClass().getClassLoader(), binding).evaluate(source, name);
        }
        return commands;
    }
}
