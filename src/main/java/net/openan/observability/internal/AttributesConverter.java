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

package net.openan.observability.internal;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import java.net.URI;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Internal validation and conversion; not a supported public API. */
public final class AttributesConverter {
    private static final Pattern CREDENTIAL = Pattern.compile("(?i)(bearer\\s+)[^\\s,;\\\"']+|((?:token|password|passwd|secret|api[_-]?key|authorization)[\\\"']?\\s*[:=]\\s*[\\\"']?(?:bearer\\s+)?)[^\\s,;\\\"']+" );
    private static final Pattern QUOTED_CREDENTIAL = Pattern.compile("(?i)((?:token|password|passwd|secret|api[_-]?key|authorization)[\"']?\\s*[:=]\\s*)(\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*')");
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\\\"']+", Pattern.CASE_INSENSITIVE);
    private static final Pattern SENSITIVE_KEY = Pattern.compile("(?i)(?:^|[._-])(?:authorization|token|password|passwd|secret|api[_-]?key)(?:$|[._-])");
    public static String clean(String value) {
        return clean(value, true);
    }
    public static String clean(String value, boolean redact) {
        return clean(value, 2048, false, redact);
    }
    /** Redacts A2A message payloads while retaining enough room for structured content. */
    public static String cleanPayload(String value) {
        return cleanPayload(value, true);
    }
    public static String cleanPayload(String value, boolean redact) {
        return clean(value, 16384, true, redact);
    }
    private static String clean(String value, int limit, boolean preserveQuotes, boolean redact) {
        if (!redact) return value.length() <= limit ? value : value.substring(0, limit);
        String masked = QUOTED_CREDENTIAL.matcher(value).replaceAll(preserveQuotes ? "$1\"[REDACTED]\"" : "$1[REDACTED]");
        masked = CREDENTIAL.matcher(masked).replaceAll("$1$2[REDACTED]");
        masked = URL.matcher(masked).replaceAll(match -> java.util.regex.Matcher.quoteReplacement(cleanUrl(match.group())));
        return masked.length() <= limit ? masked : masked.substring(0, limit);
    }
    private static String cleanUrl(String value) {
        try {
            URI uri = URI.create(value);
            if (uri.getHost() == null) return "[REDACTED_URL]";
            return new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(), uri.getPath(), null, null).toASCIIString();
        } catch (Exception e) { return "[REDACTED_URL]"; }
    }
    public static Attributes convert(Map<String, ?> input, char signal, Set<String> dimensions) {
        return convert(input, signal, dimensions, true);
    }
    public static Attributes convert(Map<String, ?> input, char signal, Set<String> dimensions, boolean redact) {
        if (input == null) throw new ValidationFailure(ValidationFailure.Reason.INVALID_ARGUMENT);
        AttributesBuilder output = Attributes.builder();
        Set<String> seen = new HashSet<>();
        for (Map.Entry<String, ?> item : input.entrySet()) {
            if (item.getKey() == null) throw new ValidationFailure(ValidationFailure.Reason.INVALID_ATTRIBUTE);
            String rawKey = item.getKey();
            String key = rawKey.startsWith(Definitions.A2A_PREFIX)
                ? rawKey.substring(Definitions.A2A_PREFIX.length()) : Definitions.shortName(rawKey);
            Definitions.Attribute definition = Definitions.attribute(key);
            if (definition == null || (!rawKey.equals(key) && !rawKey.equals(definition.name()))
                || !seen.add(key) || definition.signals().indexOf(signal) < 0 || (dimensions != null && !dimensions.contains(key))) throw new ValidationFailure(ValidationFailure.Reason.INVALID_ATTRIBUTE, definition == null ? null : key);
            Object value = item.getValue();
            if (definition.type() == Definitions.AttributeType.INTEGER) {
                if (!(value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long)) throw new ValidationFailure(ValidationFailure.Reason.INVALID_TYPE, key);
                long number = ((Number) value).longValue();
                if (key.equals("parts.number") && number < 0) throw new ValidationFailure(ValidationFailure.Reason.INVALID_VALUE, key);
                output.put(definition.name(), number);
            } else if (definition.type() == Definitions.AttributeType.BOOLEAN) {
                if (!(value instanceof Boolean)) throw new ValidationFailure(ValidationFailure.Reason.INVALID_TYPE, key);
                output.put(definition.name(), (Boolean) value);
            } else if (definition.type() == Definitions.AttributeType.STRING_ARRAY) {
                if (!(value instanceof java.util.List<?> values) || values.isEmpty()) throw new ValidationFailure(ValidationFailure.Reason.INVALID_VALUE, key);
                java.util.List<String> cleaned = new java.util.ArrayList<>();
                for (Object valueItem : values) {
                    if (!(valueItem instanceof String text) || text.isBlank()) throw new ValidationFailure(ValidationFailure.Reason.INVALID_VALUE, key);
                    cleaned.add(clean(text, redact));
                }
                output.put(io.opentelemetry.api.common.AttributeKey.stringArrayKey(definition.name()), cleaned);
            } else {
                if (!(value instanceof String)) throw new ValidationFailure(ValidationFailure.Reason.INVALID_TYPE, key);
                String s = (String) value;
                if (!definition.values().isEmpty()) {
                    s = s.toLowerCase(Locale.ROOT);
                    if (!definition.values().contains(s)) throw new ValidationFailure(ValidationFailure.Reason.INVALID_VALUE, key);
                }
                if (key.equals("gen_ai.system") && !s.equals("a2a")) throw new ValidationFailure(ValidationFailure.Reason.INVALID_VALUE, key);
                if (key.equals("operation.name") && s.isBlank()) throw new ValidationFailure(ValidationFailure.Reason.INVALID_VALUE, key);
                output.put(definition.name(), key.equals("request") || key.equals("response") ? cleanPayload(s, redact) : clean(s, redact));
            }
        }
        return output.build();
    }
    /** Omits only the A2A request/response attributes after validating the complete input. */
    public static Attributes removeA2aPayloads(Attributes attributes, boolean capture) {
        if (capture) return attributes;
        return attributes.toBuilder().remove(io.opentelemetry.api.common.AttributeKey.stringKey(Definitions.A2A_PREFIX + "request"))
            .remove(io.opentelemetry.api.common.AttributeKey.stringKey(Definitions.A2A_PREFIX + "response")).build();
    }
    public static Attributes convertGeneralLog(Map<String, ?> input, boolean redact) {
        if (input == null) return Attributes.empty();
        AttributesBuilder output = Attributes.builder();
        for (Map.Entry<String, ?> item : input.entrySet()) {
            if (item.getKey() == null || item.getKey().isBlank() || item.getValue() == null) throw new ValidationFailure(ValidationFailure.Reason.INVALID_VALUE);
            String key = item.getKey();
            Object value = item.getValue();
            if (redact && SENSITIVE_KEY.matcher(key).find()) output.put(key, "[REDACTED]");
            else if (value instanceof String text) output.put(key, clean(text, redact));
            else if (value instanceof Boolean flag) output.put(key, flag);
            else if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) output.put(key, ((Number) value).longValue());
            else if (value instanceof Float || value instanceof Double) {
                double number = ((Number) value).doubleValue();
                if (!Double.isFinite(number)) throw new ValidationFailure(ValidationFailure.Reason.INVALID_VALUE);
                output.put(key, number);
            } else if (value instanceof java.util.List<?> values) {
                java.util.List<String> cleaned = new java.util.ArrayList<>();
                for (Object itemValue : values) {
                    if (!(itemValue instanceof String text)) throw new ValidationFailure(ValidationFailure.Reason.INVALID_VALUE);
                    cleaned.add(clean(text, redact));
                }
                output.put(io.opentelemetry.api.common.AttributeKey.stringArrayKey(key), cleaned);
            } else throw new ValidationFailure(ValidationFailure.Reason.INVALID_TYPE);
        }
        return output.build();
    }
    public static Definitions.Signal selectSignal(Map<String, ?> input, Map<String, Definitions.Signal> definitions) {
        Definitions.Signal definition = selectOptionalSignal(input, definitions);
        if (definition == null) throw new ValidationFailure(ValidationFailure.Reason.INVALID_EXTENSION);
        return definition;
    }
    public static Definitions.Signal selectOptionalSignal(Map<String, ?> input, Map<String, Definitions.Signal> definitions) {
        if (input == null) throw new ValidationFailure(ValidationFailure.Reason.INVALID_ARGUMENT);
        Object extension = null;
        boolean found = false;
        for (Map.Entry<String, ?> entry : input.entrySet()) {
            if (entry.getKey() != null && Definitions.shortName(entry.getKey()).equals("extension.name")) {
                if (found) throw new ValidationFailure(ValidationFailure.Reason.INVALID_VALUE);
                found = true;
                extension = entry.getValue();
            }
        }
        if (!found) return null;
        if (!(extension instanceof String)) throw new ValidationFailure(ValidationFailure.Reason.INVALID_VALUE);
        Definitions.Signal definition = definitions.get(((String) extension).toLowerCase(Locale.ROOT));
        if (definition == null) throw new ValidationFailure(ValidationFailure.Reason.INVALID_EXTENSION);
        return definition;
    }
    public static Attributes convertSignal(Map<String, ?> input, char signal, Definitions.Signal definition, boolean requireFields, boolean redact) {
        Attributes attributes = convert(input, signal, definition.attributes(), redact);
        if (requireFields) {
            for (String key : definition.required()) {
                if (attributes.asMap().keySet().stream().noneMatch(attribute -> attribute.getKey().equals(Definitions.attributeName(key))))
                    throw new ValidationFailure(ValidationFailure.Reason.MISSING_REQUIRED_ATTRIBUTE, key);
            }
        }
        String extension = attributes.get(io.opentelemetry.api.common.AttributeKey.stringKey(Definitions.PREFIX + "extension.name"));
        String taskType = attributes.get(io.opentelemetry.api.common.AttributeKey.stringKey(Definitions.PREFIX + "task.type"));
        if (extension != null && !extension.equals(definition.extension()) || taskType != null && taskType.isBlank())
            throw new ValidationFailure(ValidationFailure.Reason.INVALID_VALUE);
        return attributes;
    }
    private AttributesConverter() {}
}
