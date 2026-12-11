/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 * Copyright (c) 2015 ForgeRock AS. All rights reserved.
 *
 * The contents of this file are subject to the terms
 * of the Common Development and Distribution License
 * (the License). You may not use this file except in
 * compliance with the License.
 *
 * You can obtain a copy of the License at
 * http://forgerock.org/license/CDDLv1.0.html
 * See the License for the specific language governing
 * permission and limitations under the License.
 *
 * When distributing Covered Code, include this CDDL
 * Header Notice in each file and include the License file
 * at http://forgerock.org/license/CDDLv1.0.html
 * If applicable, add the following below the CDDL Header,
 * with the fields enclosed by brackets [] replaced by
 * your own identifying information:
 * "Portions Copyrighted [year] [name of copyright owner]"
 *
 * Portions Copyrighted 2025-2026 3A Systems LLC.
 */

package org.forgerock.openicf.framework.server.grizzly;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;

import org.forgerock.openicf.framework.ConnectorFramework;
import org.glassfish.grizzly.websockets.WebSocketEngine;
import org.identityconnectors.common.StringUtil;
import org.identityconnectors.common.security.SecurityUtil;

public class OpenICFWebSocketServlet extends HttpServlet {

    /**
     * Servlet init parameter carrying the base64 encoded SHA1 hash of the
     * connector server key, used when no hash is passed to the constructor.
     */
    public static final String INIT_PARAM_KEY_HASH = "connectorserver.key";

    private static final long serialVersionUID = 1L;

    private final ConnectorFramework framework;
    private final String keyHash;

    private OpenICFWebSocketApplication app;

    /**
     * Builds a servlet that reads its key hash from the
     * {@link #INIT_PARAM_KEY_HASH} init parameter.
     *
     * @param framework
     *            the framework serving the connector operations.
     */
    public OpenICFWebSocketServlet(final ConnectorFramework framework) {
        this(framework, null);
    }

    /**
     * Builds a servlet authenticating clients against the supplied key hash.
     *
     * @param framework
     *            the framework serving the connector operations.
     * @param keyHash
     *            base64 encoded SHA1 hash of the connector server key; when
     *            blank the {@link #INIT_PARAM_KEY_HASH} init parameter is read
     *            instead.
     */
    public OpenICFWebSocketServlet(final ConnectorFramework framework, final String keyHash) {
        this.framework = framework;
        this.keyHash = keyHash;
    }

    @Override
    public void init(ServletConfig config) throws ServletException {
        String hash =
                StringUtil.isNotBlank(keyHash) ? keyHash : config
                        .getInitParameter(INIT_PARAM_KEY_HASH);
        if (StringUtil.isBlank(hash)) {
            throw new ServletException("The connector server key is not configured. Pass the hash"
                    + " to the constructor or set the " + INIT_PARAM_KEY_HASH
                    + " init parameter.");
        }
        // A server left on the published default or an empty key accepts any
        // client that knows it, so refuse to serve rather than authenticate
        // against it.
        if (SecurityUtil.isDefaultKeyHash(hash)) {
            throw new ServletException("The connector server key is the published default or"
                    + " empty, which would let any client authenticate. Configure a different key.");
        }
        app = new OpenICFWebSocketApplication(framework, hash);
        WebSocketEngine.getEngine().register(config.getServletContext().getContextPath(),
                "/openicf", app);
    }

    @Override
    public void destroy() {
        if (app != null) {
            WebSocketEngine.getEngine().unregister(app);
            app = null;
        }
    }
}
