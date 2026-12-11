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

import java.nio.CharBuffer;
import java.util.StringJoiner;
import org.identityconnectors.common.security.GuardedString;
import org.identityconnectors.framework.common.exceptions.InvalidAttributeValueException;

/** Builds a kadmin request for the connector's interactive SSH shell. */
public final class KadminCommand {

    private KadminCommand() {
    }

    /**
     * Builds a command from the administrator-configured command prefix, a fixed kadmin
     * operation name and individual query arguments.
     */
    public static String build(String command, String adminPrincipal, String operation, String... arguments) {
        StringJoiner query = new StringJoiner(" ").add(operation);
        for (String argument : arguments) {
            // MIT kadmin parses -q using libss, where doubled double quotes encode a literal quote.
            query.add("\"" + argument.replace("\"", "\"\"") + "\"");
        }

        StringBuilder line = new StringBuilder(command);
        if (adminPrincipal != null && !adminPrincipal.isBlank()) {
            line.append(" -p ").append(shellArgument(adminPrincipal.trim()));
        }
        return line.append(" -q ").append(shellArgument(query.toString())).toString();
    }

    /** Copies a supplied principal password and rejects terminal control characters in the copy. */
    public static GuardedString copyAndValidatePassword(GuardedString password) {
        if (password == null) {
            return null;
        }
        GuardedString copy = password.copy();
        copy.access(chars -> rejectControlCharacters(CharBuffer.wrap(chars),
                "Kerberos passwords must not contain control characters"));
        return copy;
    }

    private static String shellArgument(String value) {
        rejectControlCharacters(value, "kadmin command arguments must not contain control characters");
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }

    private static void rejectControlCharacters(CharSequence value, String message) {
        // The PTY can interpret control characters before shell quoting takes effect.
        if (value.chars().anyMatch(Character::isISOControl)) {
            throw new InvalidAttributeValueException(message);
        }
    }
}
