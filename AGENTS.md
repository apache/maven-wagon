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
# Working on Maven Wagon

## Branches and compatibility

- Start on `master` (HttpClient 5). Port applicable fixes to `wagon-3.x` (HttpClient 4.5).
  Check the imports and HTTP behavior on each branch.
- Use JDK 17 for local builds. Keep production code compatible with Java 8.
- Check public and protected members before changing a provider or a test base class.
  External projects also depend on `wagon-provider-test`, `wagon-ssh-common-test` and
  `wagon-tck-http`. Document migration steps in [the upgrade notes](src/site/markdown/index.md).

## Verification

Run the affected tests from the reactor root. For example, to check WebDAV listings
and parent creation with their dependencies, run

```sh
mvn -pl wagon-providers/wagon-webdav-jackrabbit -am \
  -Dtest=WebDavWagonFileListTest,WebDavWagonMkColTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

Check the Surefire output for both test classes. The flag lets upstream modules run
without a matching test and can also hide a misspelled test name.

Run `mvn verify` for the default build. Install the Subversion client for SCM tests.
For SSH changes, use `mvn verify -Dssh-tests -Dssh-embedded=true` to select the embedded
server tests. Use loopback addresses, ephemeral ports and temporary keys for new fixtures.

Keep the [user guide](src/site/markdown/user-guide.md) and provider pages in
`wagon-providers/<module>/src/site/markdown/` consistent with the code.
See the [development guide](src/site/markdown/developer-guide.md) for provider registration,
transfer events and the HTTP test suite.

## Regression checks

For transfers, identify the provider and protocol. Compare the destination bytes with the
source and check the missing-resource result.
