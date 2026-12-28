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
import java.net.ProxySelector;

import org.apache.hc.client5.http.impl.routing.SystemDefaultRoutePlanner;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.protocol.HttpContext;

/**
 * Selects the proxy of the JVM, as HttpClient does by default, and the local address configured for a request. The
 * local address is part of the route, so the connection pool does not share connections between local addresses.
 */
final class WagonRoutePlanner extends SystemDefaultRoutePlanner {

    /** The context attribute with the {@link InetAddress} to connect from. */
    static final String LOCAL_ADDRESS = WagonRoutePlanner.class.getName() + ".localAddress";

    WagonRoutePlanner() {
        super(ProxySelector.getDefault());
    }

    @Override
    protected InetAddress determineLocalAddress(HttpHost firstHop, HttpContext context) {
        return (InetAddress) context.getAttribute(LOCAL_ADDRESS);
    }
}
