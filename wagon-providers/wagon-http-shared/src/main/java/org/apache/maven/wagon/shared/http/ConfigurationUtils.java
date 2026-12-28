/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.wagon.shared.http;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.cookie.StandardCookieSpec;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.message.BasicHeader;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.slf4j.LoggerFactory;

/**
 * Configuration helper class
 */
public class ConfigurationUtils {

    private static final String SO_TIMEOUT = "http.socket.timeout";
    private static final String STALE_CONNECTION_CHECK = "http.connection.stalecheck";
    private static final String CONNECTION_TIMEOUT = "http.connection.timeout";
    private static final String USE_EXPECT_CONTINUE = "http.protocol.expect-continue";
    private static final String DEFAULT_PROXY = "http.route.default-proxy";
    private static final String LOCAL_ADDRESS = "http.route.local-address";
    private static final String PROXY_AUTH_PREF = "http.auth.proxy-scheme-pref";
    private static final String TARGET_AUTH_PREF = "http.auth.target-scheme-pref";
    private static final String HANDLE_AUTHENTICATION = "http.protocol.handle-authentication";
    private static final String ALLOW_CIRCULAR_REDIRECTS = "http.protocol.allow-circular-redirects";
    private static final String CONN_MANAGER_TIMEOUT = "http.conn-manager.timeout";
    private static final String COOKIE_POLICY = "http.protocol.cookie-policy";
    private static final String MAX_REDIRECTS = "http.protocol.max-redirects";
    private static final String HANDLE_REDIRECTS = "http.protocol.handle-redirects";
    private static final String REJECT_RELATIVE_REDIRECT = "http.protocol.reject-relative-redirect";
    private static final String HANDLE_CONTENT_COMPRESSION = "http.protocol.handle-content-compression";
    private static final String HANDLE_URI_NORMALIZATION = "http.protocol.handle-uri-normalization";

    private static final String COERCE_PATTERN = "%(\\w+),(.+)";

    /** The configuration is copied for every request, one warning per parameter is enough. */
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    public static void copyConfig(HttpMethodConfiguration config, RequestConfig.Builder builder) {
        if (config.isConnectionTimeoutSet()) {
            builder.setConnectTimeout(config.getConnectionTimeout(), TimeUnit.MILLISECONDS);
        }
        if (config.isReadTimeoutSet()) {
            builder.setResponseTimeout(config.getReadTimeout(), TimeUnit.MILLISECONDS);
        }

        Properties params = config.getParams();
        if (params != null) {

            Pattern coercePattern = Pattern.compile(COERCE_PATTERN);
            for (Map.Entry entry : params.entrySet()) {
                String key = (String) entry.getKey();
                String value = (String) entry.getValue();
                Matcher matcher = coercePattern.matcher(value);
                if (matcher.matches()) {
                    value = matcher.group(2);
                }

                if (key.equals(SO_TIMEOUT)) {
                    builder.setResponseTimeout(Integer.parseInt(value), TimeUnit.MILLISECONDS);
                } else if (key.equals(STALE_CONNECTION_CHECK)) {
                    if (Boolean.parseBoolean(value)) {
                        warnIgnored(key, "a pooled connection is checked when it was idle for two seconds");
                    }
                } else if (key.equals(CONNECTION_TIMEOUT)) {
                    builder.setConnectTimeout(Integer.parseInt(value), TimeUnit.MILLISECONDS);
                } else if (key.equals(USE_EXPECT_CONTINUE)) {
                    builder.setExpectContinueEnabled(Boolean.valueOf(value));
                } else if (key.equals(DEFAULT_PROXY)) {
                    try {
                        builder.setProxy(HttpHost.create(value));
                    } catch (java.net.URISyntaxException e) {
                        throw new IllegalArgumentException("Invalid default proxy: " + value, e);
                    }
                } else if (key.equals(LOCAL_ADDRESS)) {
                    // not part of RequestConfig, see copyConfig(HttpMethodConfiguration, HttpContext)
                } else if (key.equals(PROXY_AUTH_PREF)) {
                    builder.setProxyPreferredAuthSchemes(Arrays.asList(value.split(",")));
                } else if (key.equals(TARGET_AUTH_PREF)) {
                    builder.setTargetPreferredAuthSchemes(Arrays.asList(value.split(",")));
                } else if (key.equals(HANDLE_AUTHENTICATION)) {
                    builder.setAuthenticationEnabled(Boolean.valueOf(value));
                } else if (key.equals(ALLOW_CIRCULAR_REDIRECTS)) {
                    builder.setCircularRedirectsAllowed(Boolean.valueOf(value));
                } else if (key.equals(CONN_MANAGER_TIMEOUT)) {
                    builder.setConnectionRequestTimeout(Integer.parseInt(value), TimeUnit.MILLISECONDS);
                } else if (key.equals(COOKIE_POLICY)) {
                    builder.setCookieSpec(getCookieSpec(value));
                } else if (key.equals(MAX_REDIRECTS)) {
                    builder.setMaxRedirects(Integer.parseInt(value));
                } else if (key.equals(HANDLE_REDIRECTS)) {
                    builder.setRedirectsEnabled(Boolean.valueOf(value));
                } else if (key.equals(REJECT_RELATIVE_REDIRECT)) {
                    // not part of RequestConfig, see copyConfig(HttpMethodConfiguration, HttpContext)
                } else if (key.equals(HANDLE_CONTENT_COMPRESSION)) {
                    builder.setContentCompressionEnabled(Boolean.valueOf(value));
                } else if (key.equals(HANDLE_URI_NORMALIZATION)) {
                    if (Boolean.parseBoolean(value)) {
                        warnIgnored(key, "HttpClient 5 sends the path of a request as it is");
                    }
                }
            }
        }
    }

    /**
     * Copies the parameters which HttpClient 5 has no request configuration for. {@link WagonRoutePlanner} and
     * {@link WagonRedirectStrategy} read them from the context.
     */
    static void copyConfig(HttpMethodConfiguration config, HttpContext context) {
        Properties params = config.getParams();
        if (params == null) {
            return;
        }
        String localAddress = getParam(params, LOCAL_ADDRESS);
        if (localAddress != null) {
            try {
                context.setAttribute(WagonRoutePlanner.LOCAL_ADDRESS, InetAddress.getByName(localAddress));
            } catch (UnknownHostException e) {
                warnIgnored(LOCAL_ADDRESS, "unknown host " + localAddress);
            }
        }
        context.setAttribute(
                WagonRedirectStrategy.REJECT_RELATIVE_REDIRECT,
                Boolean.valueOf(getParam(params, REJECT_RELATIVE_REDIRECT)));
        context.setAttribute(
                WagonRedirectStrategy.KEEP_LOCATION,
                "false".equalsIgnoreCase(getParam(params, HANDLE_URI_NORMALIZATION)));
    }

    /** Maps the names of HttpClient 4, HttpClient 5 sends no cookies if it does not know the name. */
    private static String getCookieSpec(String name) {
        switch (name) {
            case "default":
            case "best-match":
            case "compatibility":
            case "netscape":
            case "standard":
                return StandardCookieSpec.RELAXED;
            case "standard-strict":
                return StandardCookieSpec.STRICT;
            case "ignoreCookies":
                return StandardCookieSpec.IGNORE;
            default:
                return name;
        }
    }

    private static String getParam(Properties params, String key) {
        String value = params.getProperty(key);
        if (value == null) {
            return null;
        }
        Matcher matcher = Pattern.compile(COERCE_PATTERN).matcher(value);
        return matcher.matches() ? matcher.group(2) : value;
    }

    private static void warnIgnored(String key, String reason) {
        if (WARNED.add(key)) {
            LoggerFactory.getLogger(ConfigurationUtils.class).warn("HTTP parameter {} is ignored: {}", key, reason);
        }
    }

    public static Header[] asRequestHeaders(HttpMethodConfiguration config) {
        Properties headers = config.getHeaders();
        if (headers == null) {
            return new Header[0];
        }

        Header[] result = new Header[headers.size()];

        int index = 0;
        for (Map.Entry entry : headers.entrySet()) {
            String key = (String) entry.getKey();
            String value = (String) entry.getValue();

            Header header = new BasicHeader(key, value);
            result[index++] = header;
        }

        return result;
    }

    public static HttpMethodConfiguration merge(
            HttpMethodConfiguration defaults, HttpMethodConfiguration base, HttpMethodConfiguration local) {
        HttpMethodConfiguration result = merge(defaults, base);
        return merge(result, local);
    }

    public static HttpMethodConfiguration merge(HttpMethodConfiguration base, HttpMethodConfiguration local) {
        if (base == null && local == null) {
            return null;
        } else if (base == null) {
            return local;
        } else if (local == null) {
            return base;
        } else {
            HttpMethodConfiguration result = base.copy();

            if (local.isConnectionTimeoutSet()) {
                result.setConnectionTimeout(local.getConnectionTimeout());
            }

            if (local.isReadTimeoutSet()) {
                result.setReadTimeout(local.getReadTimeout());
            }

            if (local.getHeaders() != null) {
                result.getHeaders().putAll(local.getHeaders());
            }

            if (local.getParams() != null) {
                result.getParams().putAll(local.getParams());
            }

            if (local.getUseDefaultHeaders() != null) {
                result.setUseDefaultHeaders(local.isUseDefaultHeaders());
            }

            if (local.isUsePreemptiveSet()) {
                result.setUsePreemptive(local.isUsePreemptive());
            }

            return result;
        }
    }
}
