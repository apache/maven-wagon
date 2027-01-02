<!---
 Licensed to the Apache Software Foundation (ASF) under one or more
 contributor license agreements.  See the NOTICE file distributed with
 this work for additional information regarding copyright ownership.
 The ASF licenses this file to You under the Apache License, Version 2.0
 (the "License"); you may not use this file except in compliance with
 the License.  You may obtain a copy of the License at

      http://www.apache.org/licenses/LICENSE-2.0

 Unless required by applicable law or agreed to in writing, software
 distributed under the License is distributed on an "AS IS" BASIS,
 WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 See the License for the specific language governing permissions and
 limitations under the License.
-->
# Apache Maven Wagon

[![Apache License, Version 2.0](https://img.shields.io/github/license/apache/maven-wagon.svg?label=License)](https://www.apache.org/licenses/LICENSE-2.0)
[![Maven Central](https://img.shields.io/maven-central/v/org.apache.maven.wagon/wagon.svg?label=Maven%20Central)](https://central.sonatype.com/artifact/org.apache.maven.wagon/wagon)
[![Reproducible Builds](https://img.shields.io/endpoint?url=https://raw.githubusercontent.com/jvm-repo-rebuild/reproducible-central/master/content/org/apache/maven/wagon/wagon/badge.json)](https://github.com/jvm-repo-rebuild/reproducible-central/blob/master/content/org/apache/maven/wagon/wagon/README.md)
[![Verify](https://github.com/apache/maven-wagon/actions/workflows/maven-verify.yml/badge.svg?branch=wagon-3.x)](https://github.com/apache/maven-wagon/actions/workflows/maven-verify.yml?query=branch%3Awagon-3.x)

Maven Wagon is a transport library: one API to download files from and upload files to a remote repository, with a
provider for each protocol. It requires Java 8.

The [Maven Site Plugin](https://maven.apache.org/plugins/maven-site-plugin/examples/adding-deploy-protocol.html) deploys
sites with it. Maven itself can use it for artifacts, see the
[resolver transport guide](https://maven.apache.org/guides/mini/guide-resolver-transport.html).

## Providers

| Artifact | URL schemes |
| --- | --- |
| `wagon-file` | `file` |
| `wagon-http` | `http`, `https` |
| `wagon-http-lightweight` | `http`, `https` |
| `wagon-webdav-jackrabbit` | `dav`, `davs`, `dav+http`, `dav+https` |
| `wagon-ftp` | `ftp`, `ftps`, `ftph` |
| `wagon-ssh` | `scp`, `sftp` |
| `wagon-ssh-external` | `scpexe` |
| `wagon-scm` | `scm` |

Some of them are [deprecated](src/site/markdown/index.md#deprecation-notice).

To deploy with a protocol that Maven does not support itself, add the provider to the POM as an extension, and use its
scheme in the URL of the repository or site in `distributionManagement`:

```xml
<build>
  <extensions>
    <extension>
      <groupId>org.apache.maven.wagon</groupId>
      <artifactId>wagon-ssh</artifactId>
      <version><!-- the latest release --></version>
    </extension>
  </extensions>
</build>
```

## Documentation

- [Introduction](src/site/markdown/index.md): the providers and the upgrade notes
- [User guide](src/site/markdown/user-guide.md): URL schemes, authentication, proxies, timeouts
- [HTTP configuration](src/site/markdown/http-configuration.md): headers, timeouts, authentication and system properties
  of the HTTP provider
- [Development and testing guide](src/site/markdown/developer-guide.md): how to write a provider and run its tests

The site of the latest release is at <https://maven.apache.org/wagon/>.

## Branches

| Branch | Version | HTTP client |
| --- | --- | --- |
| `master` | 4.0.0 | Apache HttpClient 5 |
| `wagon-3.x` | 3.6.x | Apache HttpClient 4.5 |

A change goes to `master` first and is then ported to `wagon-3.x` where it applies.

## Build

Use JDK 17, and install the Subversion command-line client (`svn`) for the SCM tests. The GitHub build excludes JDK 25.

```
mvn verify
```

The tests that need an SSH server are skipped by default. To run those that work with the embedded server, as the
GitHub build does:

```
mvn verify -Dssh-tests -Dssh-embedded=true
```

## Contributing

For a bug report, name the Wagon version and provider, the protocol and the transfer that failed.
Include the steps to reproduce it and the expected and actual results. Omit credentials.

See [AGENTS.md](AGENTS.md) for provider compatibility checks and an example of running selected
tests and confirming that they ran.

Report a problem or propose a change in the [GitHub issues](https://github.com/apache/maven-wagon/issues), or ask on the
[developer mailing list](https://maven.apache.org/mailing-lists.html). Pull requests are welcome; the
[Maven development guide](https://maven.apache.org/guides/development/guide-maven-development.html) describes the
process. The title of a pull request becomes its line in the release notes.

Releases follow the
[Maven release procedure](https://maven.apache.org/developers/release/maven-project-release-procedure.html).
