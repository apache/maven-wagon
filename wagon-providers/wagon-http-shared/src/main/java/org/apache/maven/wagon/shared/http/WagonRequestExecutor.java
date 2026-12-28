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
import java.io.OutputStream;

import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.impl.io.HttpRequestExecutor;
import org.apache.hc.core5.http.io.HttpClientConnection;
import org.apache.hc.core5.http.io.HttpResponseInformationCallback;
import org.apache.hc.core5.http.io.entity.HttpEntityWrapper;
import org.apache.hc.core5.http.protocol.HttpContext;

/**
 * Records whether a request was sent completely, as the context of HttpClient 4 did. A request which was not can be
 * repeated after an I/O error even if it is not idempotent, because the server cannot have processed it.
 */
final class WagonRequestExecutor extends HttpRequestExecutor {

    private static final String REQUEST_SENT = WagonRequestExecutor.class.getName() + ".requestSent";

    static boolean isRequestSent(HttpContext context) {
        return context != null && Boolean.TRUE.equals(context.getAttribute(REQUEST_SENT));
    }

    @Override
    public ClassicHttpResponse execute(
            ClassicHttpRequest request,
            HttpClientConnection connection,
            HttpResponseInformationCallback informationCallback,
            HttpContext context)
            throws IOException, HttpException {
        HttpEntity entity = request.getEntity();
        context.setAttribute(REQUEST_SENT, entity == null);
        if (entity != null) {
            request.setEntity(new HttpEntityWrapper(entity) {
                @Override
                public void writeTo(OutputStream output) throws IOException {
                    super.writeTo(output);
                    context.setAttribute(REQUEST_SENT, true);
                }
            });
        }
        try {
            ClassicHttpResponse response = super.execute(request, connection, informationCallback, context);
            // the next request with this context may fail before it gets here
            context.setAttribute(REQUEST_SENT, false);
            return response;
        } finally {
            request.setEntity(entity);
        }
    }
}
