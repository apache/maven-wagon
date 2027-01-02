---
title: Maven Wagon SSH External
author: 
  - Carlos Sanchez
date: 2006-04-16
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

# Maven Wagon SSH External

This component is an implementation of Wagon provider for SSH servers access.

It enables Maven to deploy artifacts and sites to SSH servers. It uses an external SSH program that has to be already installed in the system.

Getting files from SSH servers is not fully tested.

# Features

- Deploy files and directories to SSH servers

# Configuration

Set these elements in the `<configuration>` of the matching `<server>` in `settings.xml`:

| Element | Default | Meaning |
| --- | --- | --- |
| `sshExecutable` | `ssh` | command that runs a command on the server |
| `scpExecutable` | `scp` | command that copies a file |
| `sshArgs` | none | additional arguments for `sshExecutable` |
| `scpArgs` | none | additional arguments for `scpExecutable` |

Spaces separate arguments, and single or double quotes group them. Arguments with an unmatched quote are ignored with a
warning.

# Uploads

Wagon uploads a directory as a ZIP archive and extracts it on the server, which needs the `unzip` command for this. The
upload fails if the archive cannot be extracted.

If the path of an uploaded file contains a space or another character that a shell can interpret, Wagon uploads the file
under a temporary name and copies it on the server. The temporary file is in the directory of the target, or in the login
directory if the path of that directory contains such a character too. The user needs write access there.

# PuTTY

Set `sshExecutable` to `plink` and `scpExecutable` to `pscp` to use PuTTY. Wagon gives the password to PuTTY in a
temporary file, which it deletes after each command. Only the current user can read the file. On Windows, it has the
permissions of the temporary directory, so do not share that directory with other users.

This needs PuTTY 0.77 or later. Older versions and KiTTY (`klink`, `kscp`) do not know the option `-pwfile`. Use a private
key instead of a password there.
