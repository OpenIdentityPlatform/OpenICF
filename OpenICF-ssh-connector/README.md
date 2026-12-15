<!--
The contents of this file are subject to the terms of the Common Development and
Distribution License (the License). You may not use this file except in compliance with the
License.

You can obtain a copy of the License at legal/CDDLv1.0.txt. See the License for the
specific language governing permission and limitations under the License.

When distributing Covered Software, include this CDDL Header Notice in each file and include
the License file at legal/CDDLv1.0.txt. If applicable, add the following below the CDDL
Header, with the fields enclosed by brackets [] replaced by your own identifying
information: "Portions copyright [year] [name of copyright owner]".

Copyright 2026 3A Systems, LLC.
-->

# SSH Connector

## Upgrading

The SSH connector now uses `connectionTimeout` in milliseconds for both the
session and the shell channel. If you set `5` to get a five-second timeout
in the Java connector, change it to `5000`. Keep values already specified
in milliseconds. The default remains `5000` (five seconds).

Before upgrading to a release with SSH host key verification, provision an
OpenSSH `known_hosts` file with independently verified keys for the configured
SSH host and port. The file must be readable by the account running the
connector JVM. For a remote connector, place the file on the Java Connector
Server. The default path is `${user.home}/.ssh/known_hosts`. Set
`knownHostsFile` to use a different path.

Use an Ed25519, ECDSA, or RSA/SHA-2 host key. Servers that offer only RSA/SHA-1
signatures need a supported host key algorithm before the upgrade.

The connector bundle includes its own Bouncy Castle provider for Ed25519 on
Java 11. To apply Bouncy Castle security fixes, install an updated connector
bundle that includes the patched provider.

See the [SSH Connector guide](https://github.com/OpenIdentityPlatform/OpenICF/wiki/SSH-Connector) for configuration details.
