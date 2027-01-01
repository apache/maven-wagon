---
title: Maven Wagon HTTP
author: 
  - Carlos Sanchez
  - Olivier Lamy
date: 2013-02-05
---

<!--
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements.  See the NOTICE file
distributed with this work for additional information
regarding copyright ownership.  The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License.  You may obtain a copy of the License at

http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied.  See the License for the
specific language governing permissions and limitations
under the License.
-->

# Maven Wagon HTTP

This component is an implementation of Wagon provider for HTTP access. It uses [Apache HttpComponents Client 5.x](https://hc.apache.org/httpcomponents-client-5.6.x/) as lower level layer.

It enables Maven to use remote repositories stored in HTTP servers.

# Features

Starting with version 2.0, a pooled http connection manager is used. You can configure it through the following system properties:

- `maven.wagon.http.pool` = true/false (default true), enable/disable the pool mechanism.
- `maven.wagon.httpconnectionManager.maxPerRoute` = integer (default 20), maximum number of http(s) connection per destination.
- `maven.wagon.httpconnectionManager.maxTotal` = integer (default 40), maximum number of http(s) connection.

Other features can be configured through system properties:

- `maven.wagon.http.ssl.insecure` = `true`/`false` (`false` by default), enable/disable relaxed check of public key certificates (e.g. self-signed ones). Relaxed check means that any chain with 1 or more certificates will be considered valid if all the certificate dates in the chain are valid (dates check can be overridden as well - see below). Setting it to `true` also enables usage of the following properties:
    - `maven.wagon.http.ssl.allowall` = `true`/`false` (`false` by default), whether to match the server's X.509 certificate against a requested IP/DNS name. If `false`/unset, a regular server check will be used, which means that the server's IP/DNS must match either the first CN, the Subject field or one of the Subject Alternative Name extension values (in case Subject or SAN type is either `dNSName` or `iPAddress` - see [RFC 5280 for more details](https://tools.ietf.org/html/rfc5280)). Otherwise, no such matching will be applied.
    - `maven.wagon.http.ssl.ignore.validity.dates` = `true`/`false` (`false` by default), whether to ignore issues with certificate dates (i.e. when a certificate is expired or not yet valid).
- `maven.wagon.rto` = time in ms (default 1800000), read time out.
- `maven.wagon.http.allowInsecureRedirects` = `true`/`false` (`false` by default), also follow redirects from `https` to `http`.

Since version 3.2, the retry handler can be configured with system properties:

- `maven.wagon.http.retryHandler.class` supports this set of values:
    - `default` respects `requestSentEnabled`, `count` and `nonRetryableClasses`. It repeats an upload which was sent completely only if `requestSentEnabled` is set.
    - `standard` respects `requestSentEnabled` and `count`, and repeats all idempotent requests, uploads included. This is the default value.
    - Any fully qualified name of a [`HttpRequestRetryStrategy`](https://hc.apache.org/httpcomponents-client-5.6.x/current/httpclient5/apidocs/org/apache/hc/client5/http/HttpRequestRetryStrategy.html) implementation will be instantiated with its default constructor.<dl><dt>Attention</dt><dd>This will not work with the shaded version bundled with Maven.</dd></dl>
- `maven.wagon.http.retryHandler.requestSentEnabled` = `true`/`false` (`false` by default), also retry the requests which `default` or `standard` would not repeat once they were sent completely.
- `maven.wagon.http.retryHandler.count` = number of retries for `default` or `standard` implementations.
- `maven.wagon.http.retryHandler.nonRetryableClasses` = a comma-separated list of fully qualified class names bypassing the retries (only the `default` implementation). If not set, `InterruptedIOException`, `UnknownHostException`, `ConnectException`, `NoRouteToHostException` and `SSLException` are not retried.

By default, a response is not retried because of its status, except for the backoff after status 429. More retries can be configured with system properties:

- `maven.wagon.http.serviceUnavailableRetryStrategy.class` supports this set of values:
    - `none` does not retry. This is the default value.
    - `default` retries status 503.
    - `standard` retries status 408, 429, 500, 502, 503 and 504.
- `maven.wagon.http.serviceUnavailableRetryStrategy.retryInterval` = time in ms between the retries (default 1000).
- `maven.wagon.http.serviceUnavailableRetryStrategy.maxRetries` = number of retries (default 5).

Any other class is ignored with a warning. A custom `HttpRequestRetryStrategy` in `maven.wagon.http.retryHandler.class` can retry responses, too.

<dl>
<dt>Attention</dt>
<dd>Any retry handler can only react to exceptions when executing the request and receiving the response head. It will <i>not</i> salvage in-flight failures of ongoing response body streams.</dd>
</dl>
