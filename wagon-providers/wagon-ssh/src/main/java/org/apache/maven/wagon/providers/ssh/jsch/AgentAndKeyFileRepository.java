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
package org.apache.maven.wagon.providers.ssh.jsch;

import java.util.Arrays;
import java.util.List;
import java.util.Vector;

import com.jcraft.jsch.Identity;
import com.jcraft.jsch.IdentityRepository;

/**
 * Offers the identities of an SSH agent first and those read from key files after them.
 * <p>
 * JSch cannot combine the two itself: adding a key file while an agent repository is set stores that key in the
 * user's agent. This repository never changes the agent.
 */
class AgentAndKeyFileRepository implements IdentityRepository {
    private final IdentityRepository agent;

    private final List<Identity> keyFiles;

    AgentAndKeyFileRepository(IdentityRepository agent, List<Identity> keyFiles) {
        this.agent = agent;
        this.keyFiles = keyFiles;
    }

    @Override
    public Vector<Identity> getIdentities() {
        Vector<Identity> identities = new Vector<>(agent.getIdentities());
        for (Identity keyFile : keyFiles) {
            // servers limit the number of attempts, so do not offer a key twice
            if (!contains(identities, keyFile.getPublicKeyBlob())) {
                identities.add(keyFile);
            }
        }
        return identities;
    }

    private static boolean contains(List<Identity> identities, byte[] publicKey) {
        return publicKey != null
                && identities.stream().anyMatch(identity -> Arrays.equals(publicKey, identity.getPublicKeyBlob()));
    }

    @Override
    public String getName() {
        return agent.getName() + " and key files";
    }

    @Override
    public int getStatus() {
        return agent.getStatus();
    }

    @Override
    public boolean add(byte[] identity) {
        return false;
    }

    @Override
    public boolean remove(byte[] blob) {
        return false;
    }

    @Override
    public void removeAll() {
        // the identities belong to the agent and to the user's key files
    }
}
