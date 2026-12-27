---
title: Wagon SSH provider configuration
author:
  - Michal Maczka
---

<!--
  ~ Licensed to the Apache Software Foundation (ASF) under one
  ~ or more contributor license agreements.  See the NOTICE file
  ~ distributed with this work for additional information
  ~ regarding copyright ownership.  The ASF licenses this file
  ~ to you under the Apache License, Version 2.0 (the
  ~ "License"); you may not use this file except in compliance
  ~ with the License.  You may obtain a copy of the License at
  ~
  ~   http://www.apache.org/licenses/LICENSE-2.0
  ~
  ~ Unless required by applicable law or agreed to in writing,
  ~ software distributed under the License is distributed on an
  ~ "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
  ~ KIND, either express or implied.  See the License for the
  ~ specific language governing permissions and limitations
  ~ under the License.
  -->

<a name="Configuration_1"></a>

# Configuration

Set these elements in the `<configuration>` of the matching `<server>` in `settings.xml`:

| Element | Default | Meaning |
| --- | --- | --- |
| `strictHostKeyChecking` | `ask` | what to do with a host key that is not in the known hosts: `yes` rejects it, `ask` asks the user to confirm its fingerprint, `no` accepts it, which is unsafe |
| `preferredAuthentications` | set by JSch | comma-separated authentication methods in the order to try them, for example `publickey,password` |

```xml
<server>
  <id>ssh.server.id</id>
  <username>deploy</username>
  <privateKey>/home/deploy/.ssh/id_ed25519</privateKey>
  <configuration>
    <strictHostKeyChecking>yes</strictHostKeyChecking>
  </configuration>
</server>
```

With `ask`, an `InteractiveUserInfo` component puts the question to the user. The default, `ConsoleInteractiveUserInfo`,
asks on the console. A non-interactive build uses `NullInteractiveUserInfo`, which answers no, so an unknown host is
rejected. A program that embeds Wagon can choose another one with `setInteractiveUserInfo`.

# Private keys

A key file named in `<privateKey>`, with its `<passphrase>`, is the only key the provider offers. Without one, it tries
these in order:

1. The keys held by an SSH agent.
1. The key file `id_ed25519`, `id_ecdsa` or `id_rsa` in `~/.ssh`. On a Java runtime without Ed25519, `id_ed25519` comes
   last.

A server limits the number of login attempts. If the agent holds several other keys, the server can disconnect before the
key file is tried; name the key in `<privateKey>` then.

A key file is only used when the `<server>` has no `<password>`.

# Known hosts

A `KnownHostsProvider` component supplies the known host keys. These are available:

| Name | Class | Source of the keys |
| --- | --- | --- |
| `file` (default) | `FileKnownHostsProvider` | `~/.ssh/known_hosts`; the key of a newly accepted host is added to the file |
| `single` | `SingleKnownHostProvider` | one RSA key given in code |
| `null` | `NullKnownHostProvider` | none |

A program that embeds Wagon can choose another one with `setKnownHostsProvider`, for example a
`StreamKnownHostsProvider`, which reads the keys from an `InputStream`.
