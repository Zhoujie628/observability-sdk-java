/*
 * Copyright (c) 2026 Huawei Technologies Co., Ltd.
 * All Rights Reserved.
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 *    Licensed under the Apache License, Version 2.0 (the License); you may
 *    not use this file except in compliance with the License. You may obtain
 *    a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 *    Unless required by applicable law or agreed to in writing, software
 *    distributed under the License is distributed on an AS IS BASIS, WITHOUT
 *    WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 *    License for the specific language governing permissions and limitations
 *    under the License.
 */

package net.openan.observability.log4j2;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import net.openan.observability.ObservabilitySdk;
import net.openan.observability.SdkConfig;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.MarkerManager;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.message.SimpleMessage;
import org.apache.logging.log4j.util.SortedArrayStringMap;
import org.junit.jupiter.api.Test;

class OpenanObservabilityLog4j2AppenderTest {
    @Test void generalLogsAcceptOrdinaryMdcAndIgnoreUnmarkedEvents() throws Exception {
        verifyGeneralLogs(false);
    }

    @Test void generalLogsRedactSensitiveMdcWhenEnabled() throws Exception {
        verifyGeneralLogs(true);
    }

    private void verifyGeneralLogs(boolean redact) throws Exception {
        var received = new ConcurrentLinkedQueue<String>();
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            if (exchange.getRequestURI().getPath().equals("/v1/logs")) {
                received.add(new String(body, StandardCharsets.ISO_8859_1));
            }
            exchange.getResponseHeaders().set("Content-Type", "application/x-protobuf");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        var config = SdkConfig.builder()
                .endpoint("http://localhost:" + server.getAddress().getPort()).protocol("http/protobuf")
                .metricInterval(Duration.ofHours(1));
        if (redact) config.redactSensitiveData(true);
        try (var sdk = ObservabilitySdk.start(config.build())) {
            var appender = OpenanObservabilityLog4j2Appender.createGeneral("test", sdk.observe(), "OBS", "app.event");
            var mdc = new SortedArrayStringMap();
            mdc.putValue("ordinary.field", "ordinary-value");
            mdc.putValue("api_key", "sensitive-value");
            mdc.putValue("traceId", "11111111111111111111111111111111");
            mdc.putValue("spanId", "2222222222222222");
            var marked = Log4jLogEvent.newBuilder().setMarker(MarkerManager.getMarker("OBS"))
                .setLevel(Level.INFO).setMessage(new SimpleMessage("marked-body")).setContextData(mdc).build();
            var unmarked = Log4jLogEvent.newBuilder().setLevel(Level.INFO)
                .setMessage(new SimpleMessage("unmarked-body")).build();
            appender.append(unmarked);
            String currentTrace;
            try (var span = sdk.observe().trace("workflow", net.openan.observability.SignalKind.INTERNAL,
                    java.util.Map.of("workflow.id", "test", "workflow.type", "test", "workflow.status", "running"));
                    var scope = span.makeCurrent()) {
                currentTrace = io.opentelemetry.api.trace.Span.current().getSpanContext().getTraceId();
                appender.append(marked);
            }
            var structured = OpenanObservabilityLog4j2Appender.create("structured", sdk.observe(), "OBS", "agent.lcm");
            structured.append(marked);
            assertTrue(sdk.flush(5, TimeUnit.SECONDS));
            String payload = String.join("", received);
            assertTrue(payload.contains("marked-body"));
            assertEquals(payload.indexOf("marked-body"), payload.lastIndexOf("marked-body"));
            assertTrue(payload.contains("ordinary.field"));
            assertTrue(payload.contains("ordinary-value"));
            assertTrue(payload.contains("app.event"));
            assertTrue(payload.contains(new String(java.util.HexFormat.of().parseHex(currentTrace), StandardCharsets.ISO_8859_1)));
            assertFalse(payload.contains(new String(java.util.HexFormat.of().parseHex("11111111111111111111111111111111"), StandardCharsets.ISO_8859_1)));
            assertEquals(!redact, payload.contains("sensitive-value"));
            if (redact) assertTrue(payload.contains("[REDACTED]"));
            assertFalse(payload.contains("unmarked-body"));
        } finally {
            server.stop(0);
        }
    }
}
