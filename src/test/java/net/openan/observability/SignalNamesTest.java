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

package net.openan.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.openan.observability.internal.Definitions;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

class SignalNamesTest {
    @Test void constantsMatchBundledDefinitions() throws Exception {
        var metrics = new HashSet<>(Definitions.METRICS.keySet());
        var traces = new HashSet<>(Definitions.A2A_SPAN_NAMES);
        Definitions.NAMED_TRACES.values().forEach(signal ->
            traces.add(signal.name() == null ? signal.namePrefix() : signal.name()));
        var logs = new HashSet<String>();
        logs.add(Definitions.MESSAGE_LOG);
        Definitions.NAMED_LOGS.values().forEach(signal -> logs.add(signal.name()));
        var attributes = new HashSet<String>();
        for (String resource : java.util.List.of("observability/zh/a2at.yaml", "observability/zh/agent.yaml", "observability/zh/workflow.yaml")) {
            try (var input = getClass().getClassLoader().getResourceAsStream(resource)) {
                var root = (Map<?, ?>) new Yaml(new SafeConstructor(new LoaderOptions())).load(input);
                ((Map<?, ?>) root.get("attributes")).keySet().forEach(key -> attributes.add((String) key));
            }
        }
        assertEquals(metrics, values(SignalNames.Metric.class));
        assertEquals(traces, values(SignalNames.Trace.class));
        assertEquals(logs, values(SignalNames.Log.class));
        assertEquals(attributes, values(SignalNames.Attribute.class));
    }

    private static Set<String> values(Class<?> group) throws Exception {
        var values = new HashSet<String>();
        for (var field : group.getFields()) values.add((String) field.get(null));
        return values;
    }
}
