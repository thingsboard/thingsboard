// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.ws;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Created by ashvayka on 27.03.18.
 */
public class WsSessionMetaData {
    private WebSocketSessionRef sessionRef;
    private long lastActivityTime;
    // Removed together with the session, so a command that completes after cleanup cannot recreate it.
    private final Map<CmdKey, Integer> subIdsByCmd = new ConcurrentHashMap<>();

    public WsSessionMetaData(WebSocketSessionRef sessionRef) {
        super();
        this.sessionRef = sessionRef;
        this.lastActivityTime = System.currentTimeMillis();
    }

    public WebSocketSessionRef getSessionRef() {
        return sessionRef;
    }

    public void setSessionRef(WebSocketSessionRef sessionRef) {
        this.sessionRef = sessionRef;
    }

    // Keyed by type too: clients may reuse a cmdId across attribute, time series and log commands.
    public Integer putSubId(WsCmdType type, int cmdId, int subId) {
        return subIdsByCmd.put(new CmdKey(type, cmdId), subId);
    }

    public Integer removeSubId(WsCmdType type, int cmdId) {
        return subIdsByCmd.remove(new CmdKey(type, cmdId));
    }

    public long getLastActivityTime() {
        return lastActivityTime;
    }

    public void setLastActivityTime(long lastActivityTime) {
        this.lastActivityTime = lastActivityTime;
    }

    @Override
    public String toString() {
        return "WsSessionMetaData [sessionRef=" + sessionRef + ", lastActivityTime=" + lastActivityTime + "]";
    }

    private record CmdKey(WsCmdType type, int cmdId) {
    }
}
