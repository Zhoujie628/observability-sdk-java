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

/** Fixed diagnostic reasons; no caller-provided names or values are included. */
public final class ValidationFailure extends IllegalArgumentException {
    public enum Reason { UNKNOWN_SIGNAL, INVALID_KIND, INVALID_ATTRIBUTE, INVALID_TYPE, INVALID_VALUE,
        MISSING_REQUIRED_ATTRIBUTE, INVALID_EXTENSION, INVALID_ARGUMENT }
    private final Reason reason;
    private final String knownAttribute;
    public ValidationFailure(Reason reason) { this(reason, null); }
    public ValidationFailure(Reason reason, String knownAttribute) {
        super(reason.name());
        this.reason = reason;
        this.knownAttribute = knownAttribute;
    }
    public static String reason(Throwable failure) {
        return failure instanceof ValidationFailure validation ? validation.reason.name() : "INTERNAL_ERROR";
    }
    /** Logs only known schema attributes and caller location when explicitly enabled. */
    public static void debug(java.util.logging.Logger logger, Throwable failure) {
        if (!logger.isLoggable(java.util.logging.Level.FINE)) return;
        String attribute = failure instanceof ValidationFailure validation ? validation.knownAttribute : null;
        String caller = StackWalker.getInstance().walk(frames -> frames
            .filter(frame -> !frame.getClassName().equals(ValidationFailure.class.getName()))
            .filter(frame -> !frame.getClassName().equals("net.openan.observability.Observability"))
            .filter(frame -> !frame.getClassName().equals("net.openan.observability.ObservationSpan"))
            .findFirst().map(frame -> frame.getClassName() + ":" + frame.getLineNumber()).orElse("unknown"));
        logger.fine("Observation rejected caller=" + caller + (attribute == null ? "" : " attribute=" + attribute));
    }

}
