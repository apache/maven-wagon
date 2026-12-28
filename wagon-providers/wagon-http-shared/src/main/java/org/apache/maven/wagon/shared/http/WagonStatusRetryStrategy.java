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

import java.io.IOException;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.apache.hc.client5.http.RequestRetryStrategy;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.HttpStatus;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.util.TimeValue;

/**
 * Repeats a request because of the status of its response. It is separate from the strategy for I/O errors because
 * each of them counts its own retries.
 */
final class WagonStatusRetryStrategy implements RequestRetryStrategy {

    /** The statuses of the {@code default} serviceUnavailableRetryStrategy. */
    static final List<Integer> DEFAULT_STATUSES = Collections.singletonList(HttpStatus.SC_SERVICE_UNAVAILABLE);

    /** The statuses of the {@code standard} serviceUnavailableRetryStrategy. */
    static final List<Integer> STANDARD_STATUSES = Collections.unmodifiableList(Arrays.asList(
            HttpStatus.SC_REQUEST_TIMEOUT,
            HttpStatus.SC_TOO_MANY_REQUESTS,
            HttpStatus.SC_INTERNAL_SERVER_ERROR,
            HttpStatus.SC_BAD_GATEWAY,
            HttpStatus.SC_SERVICE_UNAVAILABLE,
            HttpStatus.SC_GATEWAY_TIMEOUT));

    private final Collection<Integer> statuses;

    private final int maxRetries;

    private final TimeValue retryInterval;

    WagonStatusRetryStrategy(Collection<Integer> statuses, int maxRetries, TimeValue retryInterval) {
        this.statuses = statuses;
        this.maxRetries = maxRetries;
        this.retryInterval = retryInterval;
    }

    @Override
    public Optional<TimeValue> retryRequest(
            HttpRequest request, IOException exception, int execCount, HttpContext context) {
        return Optional.empty();
    }

    @Override
    public Optional<TimeValue> retryRequest(
            HttpRequest request, HttpResponse response, int execCount, HttpContext context) {
        return execCount <= maxRetries && statuses.contains(response.getCode())
                ? Optional.of(retryInterval)
                : Optional.empty();
    }
}
