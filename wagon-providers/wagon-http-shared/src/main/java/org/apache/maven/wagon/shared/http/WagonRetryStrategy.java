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

import javax.net.ssl.SSLException;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy;
import org.apache.hc.core5.http.HttpEntityContainer;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.util.TimeValue;

/**
 * Repeats a request after an I/O error, but never because of the status of a response: 429 is left to the backoff in
 * {@link AbstractHttpClientWagon}, which waits between the requests, other statuses to {@link WagonStatusRetryStrategy}.
 */
final class WagonRetryStrategy extends DefaultHttpRequestRetryStrategy {

    static final List<Class<? extends IOException>> NON_RETRYABLE_EXCEPTIONS =
            Collections.unmodifiableList(Arrays.asList(
                    InterruptedIOException.class,
                    UnknownHostException.class,
                    ConnectException.class,
                    NoRouteToHostException.class,
                    SSLException.class));

    private final boolean retrySentUploads;

    private final boolean requestSentEnabled;

    /**
     * @param maxRetries how often a request is repeated, not at all if negative
     * @param nonRetryableExceptions the I/O errors which are final
     * @param retrySentUploads whether an idempotent request with a body is repeated if it was sent completely
     * @param requestSentEnabled whether every request is repeated if it was sent completely
     */
    WagonRetryStrategy(
            int maxRetries,
            Collection<Class<? extends IOException>> nonRetryableExceptions,
            boolean retrySentUploads,
            boolean requestSentEnabled) {
        super(
                Math.max(maxRetries, 0),
                TimeValue.ZERO_MILLISECONDS,
                nonRetryableExceptions,
                Collections.<Integer>emptyList());
        this.retrySentUploads = retrySentUploads;
        this.requestSentEnabled = requestSentEnabled;
    }

    @Override
    public boolean retryRequest(HttpRequest request, IOException exception, int execCount, HttpContext context) {
        return super.retryRequest(request, exception, execCount, context)
                && (requestSentEnabled || !WagonRequestExecutor.isRequestSent(context) || isRepeatedWhenSent(request));
    }

    @Override
    protected boolean handleAsIdempotent(HttpRequest request) {
        // decided in retryRequest, which knows whether the request was sent
        return true;
    }

    private boolean isRepeatedWhenSent(HttpRequest request) {
        if (retrySentUploads) {
            return super.handleAsIdempotent(request);
        }
        return !(request instanceof HttpEntityContainer) || ((HttpEntityContainer) request).getEntity() == null;
    }
}
