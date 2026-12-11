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

package org.forgerock.openicf.framework.server.grizzly;

import static org.testng.Assert.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.Enumeration;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;

import org.forgerock.openicf.framework.ConnectorFramework;
import org.identityconnectors.common.security.SecurityUtil;
import org.testng.annotations.Test;

/**
 * Pins the key checks {@link OpenICFWebSocketServlet#init(ServletConfig)}
 * makes before it registers the application, and the hash it then hands to
 * the application.
 */
public class OpenICFWebSocketServletTest {

    private static final String ROTATED_KEY_HASH =
            SecurityUtil.computeBase64SHA1Hash("rotated".toCharArray());

    private static ServletConfig config(final String keyHash) {
        return config(keyHash, null);
    }

    /**
     * @param context
     *            the context {@code init()} registers the application in; when
     *            null, reaching it fails the test.
     */
    private static ServletConfig config(final String keyHash, final ServletContext context) {
        return new ServletConfig() {
            @Override
            public String getServletName() {
                return "openicf";
            }

            @Override
            public ServletContext getServletContext() {
                if (context == null) {
                    throw new AssertionError(
                            "init() must fail before it registers the application");
                }
                return context;
            }

            @Override
            public String getInitParameter(String name) {
                return OpenICFWebSocketServlet.INIT_PARAM_KEY_HASH.equals(name) ? keyHash : null;
            }

            @Override
            public Enumeration<String> getInitParameterNames() {
                return Collections.enumeration(Collections.singleton(
                        OpenICFWebSocketServlet.INIT_PARAM_KEY_HASH));
            }
        };
    }

    @Test(expectedExceptions = ServletException.class,
            expectedExceptionsMessageRegExp = ".*published default.*")
    public void refusesPublishedDefaultKeyFromConstructor() throws Exception {
        new OpenICFWebSocketServlet(null, SecurityUtil.DEFAULT_KEY_HASH).init(config(null));
    }

    @Test(expectedExceptions = ServletException.class,
            expectedExceptionsMessageRegExp = ".*published default.*")
    public void refusesPublishedDefaultKeyFromInitParameter() throws Exception {
        new OpenICFWebSocketServlet(null).init(config(SecurityUtil.DEFAULT_KEY_HASH));
    }

    /**
     * The constructor hash wins, so a valid init parameter must not hide a
     * default key passed to the constructor.
     */
    @Test(expectedExceptions = ServletException.class,
            expectedExceptionsMessageRegExp = ".*published default.*")
    public void prefersConstructorOverInitParameter() throws Exception {
        new OpenICFWebSocketServlet(null, SecurityUtil.DEFAULT_KEY_HASH)
                .init(config(ROTATED_KEY_HASH));
    }

    /**
     * A blank constructor hash means "not given", so the init parameter is
     * read instead rather than the blank refused outright.
     */
    @Test(expectedExceptions = ServletException.class,
            expectedExceptionsMessageRegExp = ".*published default.*")
    public void blankConstructorHashFallsBackToInitParameter() throws Exception {
        new OpenICFWebSocketServlet(null, " ").init(config(SecurityUtil.DEFAULT_KEY_HASH));
    }

    @Test(expectedExceptions = ServletException.class,
            expectedExceptionsMessageRegExp = ".*published default or empty.*")
    public void refusesEmptyKey() throws Exception {
        new OpenICFWebSocketServlet(null).init(config(SecurityUtil.EMPTY_KEY_HASH));
    }

    @Test
    public void handsTheConstructorHashToTheApplication() throws Exception {
        assertEquals(registeredKeyHash(ROTATED_KEY_HASH, null), ROTATED_KEY_HASH);
    }

    @Test
    public void handsTheInitParameterHashToTheApplication() throws Exception {
        assertEquals(registeredKeyHash(null, ROTATED_KEY_HASH), ROTATED_KEY_HASH);
    }

    /**
     * Runs a successful {@code init()} and returns the hash the registered
     * application authenticates clients against.
     *
     * The application is registered under a context path of its own: the
     * Grizzly {@code WebSocketEngine} is JVM-wide, and registering on the
     * root {@code /openicf} would replace the application of the test
     * servers other classes keep running there, while {@code destroy()} would
     * then leave nothing on that path to answer their upgrades.
     */
    private String registeredKeyHash(String constructorHash, String initParameterHash)
            throws Exception {
        ServletContext context = (ServletContext) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] { ServletContext.class },
                (proxy, method, args) -> "getContextPath".equals(method.getName())
                        ? "/servlet-key-test" : null);
        try (ConnectorFramework framework = new ConnectorFramework(getClass().getClassLoader())) {
            OpenICFWebSocketServlet servlet =
                    new OpenICFWebSocketServlet(framework, constructorHash);
            servlet.init(config(initParameterHash, context));
            try {
                Field app = OpenICFWebSocketServlet.class.getDeclaredField("app");
                app.setAccessible(true);
                return ((OpenICFWebSocketApplication) app.get(servlet)).keyHash;
            } finally {
                servlet.destroy();
            }
        }
    }

    @Test(expectedExceptions = ServletException.class,
            expectedExceptionsMessageRegExp = ".*not configured.*")
    public void refusesMissingKey() throws Exception {
        new OpenICFWebSocketServlet(null).init(config(null));
    }

    @Test(expectedExceptions = ServletException.class,
            expectedExceptionsMessageRegExp = ".*not configured.*")
    public void refusesBlankKey() throws Exception {
        new OpenICFWebSocketServlet(null, " ").init(config(" "));
    }
}
