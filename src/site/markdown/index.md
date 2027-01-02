---
title: Introduction
author: 
  - Jason van Zyl
  - Hervé Boutemy
---

<!--
/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
-->

# Maven Wagon

<a id="Wagon_dependencies"></a>

Maven Wagon provides a [common API](./wagon-provider-api/) for downloading and uploading files.
Choose a provider for the protocol your repository uses.

| Provider | URL schemes | Implementation |
| --- | --- | --- |
| [File](./wagon-providers/wagon-file/) | `file` | Local file system |
| [HTTP](./wagon-providers/wagon-http/) | `http`, `https` | Apache HttpClient 5 ([configuration](./wagon-providers/wagon-http/#Configuration)) |
| [HTTP lightweight](./wagon-providers/wagon-http-lightweight/) | `http`, `https` | JDK `HttpURLConnection` |
| [WebDAV](./wagon-providers/wagon-webdav-jackrabbit/) | `dav`, `davs`, `dav+http`, `dav+https` | Apache HttpClient 5 |
| [FTP](./wagon-providers/wagon-ftp/) | `ftp`, `ftps`, `ftph` | Apache Commons Net |
| [SSH](./wagon-providers/wagon-ssh/) | `scp`, `sftp` | JSch |
| [SSH external](./wagon-providers/wagon-ssh-external/) | `scpexe` | External SSH and SCP commands |
| [SCM](./wagon-providers/wagon-scm/) (deprecated) | `scm` | Maven SCM |

The [user guide](./user-guide.html) compares the operations each provider supports.
The HTTP and WebDAV providers share `wagon-http-shared`. Both SSH providers use `wagon-ssh-common`.
The development guide explains how to use the [provider tests](./developer-guide.html#Testing_with_wagon-provider-test)
and the [HTTP test suite](./developer-guide.html#The_HTTP_TCK).

# Upgrade from 3.6.0 to 4.0.0-M1

HTTP and WebDAV use HttpClient 5.7. Recompile custom providers against the new
`org.apache.hc` types. A binary calling `AbstractHttpClientWagon.getHttpClient()`
can fail with `NoSuchMethodError` because its return type changed.

For a custom retry policy, replace the HttpClient 4 handler with a strategy.
For example, these constructors select three retries with the standard policy.

```java
// 3.6
new org.apache.http.impl.client.StandardHttpRequestRetryHandler(3, false);
// 4.0
new org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy(
    3, org.apache.hc.core5.util.TimeValue.ofMilliseconds(0));
```

For `maven.wagon.http.retryHandler.class`, supply a class implementing
`HttpRequestRetryStrategy` with a public no-argument constructor.
The strategy also decides which responses are retried, so it replaces a custom
`maven.wagon.http.serviceUnavailableRetryStrategy.class` too. The strategy in the example
retries status 429 and 503, which the 3.6 handler did not. The values `none`, `default` and
`standard` of the property still work.

Wagon 3.6 replaced `//` in the path of a request with `/` unless the parameter
`http.protocol.handle-uri-normalization` was `false`. Wagon 4.0 does this only for the location
of a redirect, and logs a warning if the parameter is `true`. The parameter
`http.connection.stalecheck` has no effect any more and logs a warning if it is `true`. A pooled
connection is checked after two seconds without use.

The HTTP TCK, `wagon-tck-http`, uses the HTTP server of the JDK and no longer depends on Jetty and the
Servlet API. `ServerFixture` has no `addServlet()`, `addFilter()`, `getServer()` and `getWebappContext()`.
Pass a `com.sun.net.httpserver.HttpHandler` to `addHandler()`, which 3.6 has too, so tests can
change before the upgrade. The path of a handler includes everything below it, and the handler has to close
the `HttpExchange`. The server sends whole files only: no directory listings, no ranges, and no
`304 Not Modified`.

| 3.6 | 4.0 |
|---|---|
| `addServlet("/slow/*", new LatencyServlet(2000))` | `addHandler("/slow", new LatencyHandler(2000))` |
| `RedirectionServlet` | `RedirectionHandler` |
| `ErrorCodeServlet`, `ServletExceptionServlet` | `ErrorCodeHandler` |
| `addFilter()` and the filters | none, a handler can inspect the requests for its path, but it replaces the files there |

If your test extends `WagonTestCase`, remove any override of `getName()` before
recompiling. The method is now protected and final. Neither `WagonTestCase`
nor `CommandExecutorTestCase` supports `setName(String)` in 4.0.
For a test-specific file name, inject Jupiter's `TestInfo` into a `@BeforeEach`
method and store the name in your own field. Use `getTestMethod()` for the
Java method name or `getDisplayName()` for the display name.

`HttpWagonTestCase` in `wagon-provider-test` uses the HTTP server of the JDK, and the artifact no longer depends
on Jetty and the Servlet API. 3.6 has the replacements of the methods too, so these tests can change before the
upgrade. Subclasses of the handlers have to change with it.

| 3.6 | 4.0 |
|---|---|
| `createContext(Server, File)` | `createRepositoryHandler(File)` |
| `addConnector(Server)` for TLS | `getServerSslContext()` |
| `getLocalPort(Server)`, `getRepositoryUrl(Server)` | `getTestRepositoryPort()` for the port of the repository |
| `PutHandler`, `RedirectHandler` and `TestSecurityHandler` are Jetty handlers | they implement `com.sun.net.httpserver.HttpHandler` |

# Upgrade from 3.5.3

For a direct upgrade, apply the HTTP changes above and check each item below.
Both versions require Java 8. The milestone still ships the deprecated providers.

- **Dependencies.** Declare libraries used by your code directly. Check the
  resolved graph with `mvn dependency:tree -Dincludes=org.codehaus.plexus:plexus-utils`.
  SCM and test support can still bring in this library transitively.
- **Component descriptors.** The providers no longer ship `META-INF/plexus/components.xml`; they are indexed in
  `META-INF/sisu`. Maven is not affected. `plexus-container-default`, and a Sisu container with classpath scanning
  switched off, no longer find them.
- **Test support classes.** `WagonTestCase` and the classes built on it use JUnit 5 and no longer extend
  `PlexusTestCase`; `customizeContext()`, `runTest()`, `verifyMock()` and `testSkipped` are gone. `HttpWagonTests`
  no longer has `getConfigurator()`, `getPortPropertyValue()`, `getRepo()` and `getTmpfiles()`. `ScpCommand` and
  `ScpCommandFactory` are gone from `wagon-ssh-common-test`. Tests of an external provider written against 3.5.3 need to
  be adapted.
- **Custom providers.** Downloads to a stream no longer pass through the deprecated `getTransfer` method with an `int`
  size limit. A provider which overrides it needs to override the one with a `long` limit.
- **FTP** transfers fail when the server reports an error at the end or never confirms the transfer. They were reported
  as successful before.
- **FTPS** protects the data connection by default, see `dataChannelProtection` in the
  [FTP provider](./wagon-providers/wagon-ftp/). The certificate of the server has to be issued by an authority in the
  trust store of the JVM.
- **SSH** uses the `com.github.mwiede:jsch` fork. It has the same packages as `com.jcraft:jsch`, so keep only one of
  them on a class path. Pageant needs JNA, which is no longer a dependency.
- **PuTTY.** A password for `plink` or `pscp` needs PuTTY 0.77 or later and does not work with KiTTY, see the
  [external SSH provider](./wagon-providers/wagon-ssh-external/).
- **SSH authentication** uses only the key named in `settings.xml` if there is one. Otherwise it tries the keys of the
  SSH agent and then a default key file, which is the first of `id_rsa`, `id_ecdsa` and `id_ed25519` that
  exists. `id_dsa` is no longer looked for. An Ed25519 key needs Java 15 or later, or
  `org.bouncycastle:bcprov-jdk18on` on the class path of the provider.
- **SSH paths** are quoted, so the shell of the server no longer expands variables such as `$HOME` in the path of a
  repository URL. Write the absolute path instead.
- **Directory uploads over SSH** now use the configured directory mode. If no file mode is configured, it also
  limits the mode of the uploaded files.
- **SFTP uploads** of large files can take longer, because JSch now waits for the server to confirm written data so that an
  upload does not hang. `-Djsch.use_sftp_write_flush_workaround=no` turns this off.
- **Old SSH servers.** `ssh-rsa` host keys and signatures, SHA-1 key exchange and CBC ciphers are off by default, so a
  server that supports nothing newer fails with `Algorithm negotiation fail` or `Auth fail`. Name the algorithms it
  needs in a system property, for example `-Djsch.server_host_key=ssh-rsa`, `-Djsch.client_pubkey=ssh-rsa`,
  `-Djsch.kex=diffie-hellman-group14-sha1` or `-Djsch.cipher=aes128-cbc`. The value replaces the default list.
- **HTTPS host names.** A wildcard in a certificate matches only one label: `*.example.com` is valid for
  `a.example.com`, but no longer for `a.b.example.com`. An IP address in a repository URL has to be listed as a
  subject alternative name of the certificate.
- **WebDAV.** `wagon-webdav-jackrabbit` no longer depends on `jackrabbit-webdav`, and its jar no longer contains classes
  in `org.apache.jackrabbit` packages. A project which used the library through this provider needs to declare it.
- **HTTP redirects** from `https` to `http` are not followed.
  `-Dmaven.wagon.http.allowInsecureRedirects=true` restores the previous behavior.
- **HTTP headers** configured for a repository are not sent to another origin on a redirect.
  `-Dmaven.wagon.http.originScopedHeaders=false` restores the previous behavior.
- **HTTP credentials** of a repository without a port in its URL are used for the default port of the protocol.
  `http` credentials are also used for `https` on port 443. If the repository redirects to another port that needs
  them, set the `port` of `basicAuth` to `ANY`.
- **HTTP cookies** are kept from `connect` to `disconnect` and are not shared with other connections. Earlier versions
  shared them between all connections in the JVM.
- **HTTP lightweight** follows the same rules for redirects, headers and credentials, but it has no `basicAuth` setting.
  See the [HTTP lightweight provider](./wagon-providers/wagon-http-lightweight/).
- **SCM links.** A transfer with `wagon-scm` fails if a symbolic link in the repository leads out of the checkout.

## Transfer fixes since 3.5.3

- An empty download creates a zero-byte file or truncates the previous contents. The file provider
  also does this for empty uploads.
- `StreamWagon.getToStream` can download more than 2 GiB. Providers that set a byte limit on
  `AbstractWagon.transfer` can read the remaining bytes from the input after the transfer.
- With `maven.wagon.http.serviceUnavailableRetryStrategy.class=standard`, the configured
  `maxRetries` now limits retries for HTTP 429. Earlier versions restarted the retry counter
  after each backoff. Use `none` (the default) or `default` for exponential backoff on 429.
  A nonpositive initial delay disables exponential backoff.
- After an HTTP 429 retry succeeds, the HTTP provider returns the new response body for a download
  or reports a single completion event for an upload.
- The upload of a stream is repeated with its content if the server answers HTTP 429. Earlier versions
  repeated the request without the content. If `http.protocol.expect-continue` is set to `false`, the stream
  is not buffered and the upload fails.
- If an HTTP or WebDAV upload is sent again after a redirect or a retry, listeners receive `transferStarted` again, so
  `ChecksumObserver` returns the checksum of the file and not of the content sent twice.
- An HTTP or WebDAV upload of a stream with a known length reads exactly that length and fails if the stream ends early.
- `getIfNewer` sends `If-Modified-Since` in the date format of the HTTP standard, so a strict server can answer that the
  file has not changed.
- [HTTP lightweight](./wagon-providers/wagon-http-lightweight/) reads responses compressed with `deflate` correctly.
- The upload of a directory with `scpexe` fails if the server cannot extract the archive, for example because `unzip` is
  not installed. Earlier versions reported success.
- After `getIfNewer` skipped an unchanged file over FTP, `resourceExists` no longer returns `false` for it.
- [WebDAV](./wagon-providers/wagon-webdav-jackrabbit/) listings preserve literal plus signs and
  include children listed before their parent, even when a reverse proxy changes the path.

# Deprecation Notice

`wagon-scm` is deprecated since 3.6.0. To publish a site to SCM, use the
[maven-scm-publish-plugin](/plugins/maven-scm-publish-plugin/).

The following Wagon providers are deprecated and will be removed in version 4.0.0:

- [HTTP lightweight](./wagon-providers/wagon-http-lightweight/)

- [FTP](./wagon-providers/wagon-ftp/)

- [SSH/SCP](./wagon-providers/wagon-ssh/)

- [WebDAV](./wagon-providers/wagon-webdav-jackrabbit/)

