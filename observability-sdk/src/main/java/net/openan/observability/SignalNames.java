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

/** Names accepted by the bundled signal definitions; prefix constants require a nonempty suffix. */
public final class SignalNames {
    /** Trace input names. */
    public static final class Trace {
        public static final String CANCEL_TASK = "CancelTask";
        public static final String CREATE_TASK_PUSH_NOTIFICATION_CONFIG = "CreateTaskPushNotificationConfig";
        public static final String DELETE_TASK_PUSH_NOTIFICATION_CONFIG = "DeleteTaskPushNotificationConfig";
        public static final String GET_EXTENDED_AGENT_CARD = "GetExtendedAgentCard";
        public static final String GET_TASK = "GetTask";
        public static final String GET_TASK_PUSH_NOTIFICATION_CONFIG = "GetTaskPushNotificationConfig";
        public static final String LIST_TASK_PUSH_NOTIFICATION_CONFIGS = "ListTaskPushNotificationConfigs";
        public static final String LIST_TASKS = "ListTasks";
        public static final String SEND_MESSAGE = "SendMessage";
        public static final String SEND_PUSH_NOTIFICATION = "SendPushNotification";
        public static final String SEND_STREAMING_MESSAGE = "SendStreamingMessage";
        public static final String SEND_STREAMING_MESSAGE_END = "SendStreamingMessage-end";
        public static final String SEND_STREAMING_MESSAGE_EVENT = "SendStreamingMessage-event";
        public static final String SUBSCRIBE_TO_TASK = "SubscribeToTask";
        public static final String SUBSCRIBE_TO_TASK_END = "SubscribeToTask-end";
        public static final String SUBSCRIBE_TO_TASK_EVENT = "SubscribeToTask-event";
        public static final String STEP_PREFIX = "step.";
        public static final String SUBSTEP_PREFIX = "substep.";
        public static final String WORKFLOW = "workflow";
        private Trace() {}
    }
    /** Metric input names. */
    public static final class Metric {
        public static final String AUTHORIZATION_COUNT = "authorization.count";
        public static final String AUTHORIZATION_DURATION = "authorization.duration";
        public static final String GEN_AI_AGENT_A2A_STREAMING_DURATION = "gen_ai.agent.a2a.streaming.duration";
        public static final String GEN_AI_CLIENT_INFERENCE_USAGE_INPUT_TOKENS = "gen_ai.client.inference.usage.input_tokens";
        public static final String GEN_AI_CLIENT_INFERENCE_USAGE_OUTPUT_TOKENS = "gen_ai.client.inference.usage.output_tokens";
        public static final String GEN_AI_CLIENT_OPERATION_DURATION = "gen_ai.client.operation.duration";
        public static final String NEGOTIATION_COUNT = "negotiation.count";
        public static final String NEGOTIATION_ROUNDS = "negotiation.rounds";
        public static final String NOTIFICATION_COUNT = "notification.count";
        public static final String STEP_COUNT = "step.count";
        public static final String STEP_DURATION = "step.duration";
        public static final String SUBSTEP_COUNT = "substep.count";
        public static final String SUBSTEP_DURATION = "substep.duration";
        public static final String TASK_COUNT = "task.count";
        public static final String TASK_DURATION = "task.duration";
        public static final String WORKFLOW_COUNT = "workflow.count";
        public static final String WORKFLOW_DURATION = "workflow.duration";
        private Metric() {}
    }
    /** Log input names. */
    public static final class Log {
        public static final String AGENT_LCM = "agent.lcm";
        public static final String MESSAGE = "message";
        public static final String STEP = "step";
        public static final String SUBSTEP = "substep";
        public static final String WORKFLOW = "workflow";
        private Log() {}
    }
    /** Attribute input names. */
    public static final class Attribute {
        public static final String AGENT_ROLE = "agent.role";
        public static final String AGENT_SKILLS = "agent.skills";
        public static final String AGENT_STATE = "agent.state";
        public static final String ARTIFACT_APPEND = "artifact.append";
        public static final String ARTIFACT_LAST_CHUNK = "artifact.last_chunk";
        public static final String ARTIFACT_NAME = "artifact.name";
        public static final String AUTHORIZATION_POLICY_OPERATION_TYPE = "authorization.policy.operation.type";
        public static final String AUTHORIZATION_RESULT = "authorization.result";
        public static final String AUTHORIZATION_STAGE = "authorization.stage";
        public static final String BUSINESS_CUSTOMER = "business.customer";
        public static final String BUSINESS_DOMAIN = "business.domain";
        public static final String CONFIG_ID = "config_id";
        public static final String CONTEXT_ID = "context_id";
        public static final String ERROR_TYPE = "error.type";
        public static final String EXTENSION_NAME = "extension.name";
        public static final String EXTENSIONS = "extensions";
        public static final String GEN_AI_AGENT_ID = "gen_ai.agent.id";
        public static final String GEN_AI_AGENT_NAME = "gen_ai.agent.name";
        public static final String GEN_AI_AGENT_VERSION = "gen_ai.agent.version";
        public static final String GEN_AI_OPERATION_NAME = "gen_ai.operation.name";
        public static final String GEN_AI_PROVIDER_NAME = "gen_ai.provider.name";
        public static final String GEN_AI_REQUEST_MODEL = "gen_ai.request.model";
        public static final String GEN_AI_RESPONSE_MODEL = "gen_ai.response.model";
        public static final String GEN_AI_SYSTEM = "gen_ai.system";
        public static final String GEN_AI_TOKEN_MODALITY = "gen_ai.token.modality";
        public static final String MESSAGE_ID = "message_id";
        public static final String NEGOTIATION_ID = "negotiation.id";
        public static final String NEGOTIATION_MAX_ROUNDS = "negotiation.max_rounds";
        public static final String NEGOTIATION_PERFORMATIVE = "negotiation.performative";
        public static final String NEGOTIATION_RESULT = "negotiation.result";
        public static final String NEGOTIATION_ROUND = "negotiation.round";
        public static final String NEGOTIATION_TOTAL_ROUNDS = "negotiation.total_rounds";
        public static final String NOTIFICATION_RESULT = "notification.result";
        public static final String NOTIFICATION_TOPIC = "notification.topic";
        public static final String OPERATION_NAME = "operation.name";
        public static final String PARTS_NUMBER = "parts.number";
        public static final String PROTOCOL_VERSION = "protocol.version";
        public static final String PUSH_NOTIFICATION_URL = "push.notification.url";
        public static final String PUSH_NOTIFICATION_EVENT_KIND = "push_notification.event_kind";
        public static final String REQUEST = "request";
        public static final String RESPONSE = "response";
        public static final String ROLE = "role";
        public static final String STREAMING_EVENT = "streaming-event";
        public static final String SUBSTEP_AUTOMATED = "substep.automated";
        public static final String SUBSTEP_NAME = "substep.name";
        public static final String SUBSTEP_STATUS = "substep.status";
        public static final String TASK_OBJECT = "task.object";
        public static final String TASK_STATUS = "task.status";
        public static final String TASK_STATUS_STATE = "task.status.state";
        public static final String TASK_TYPE = "task.type";
        public static final String TASK_ID = "task_id";
        public static final String TRANSPORT = "transport";
        public static final String USAGE_INPUT_TOKENS = "usage.input_tokens";
        public static final String USAGE_OUTPUT_TOKENS = "usage.output_tokens";
        public static final String WORKFLOW_AUTOMATED = "workflow.automated";
        public static final String WORKFLOW_ID = "workflow.id";
        public static final String WORKFLOW_NAME = "workflow.name";
        public static final String WORKFLOW_SESSION_ID = "workflow.session_id";
        public static final String WORKFLOW_STATUS = "workflow.status";
        public static final String WORKFLOW_STEP_AUTOMATED = "workflow.step.automated";
        public static final String WORKFLOW_STEP_ID = "workflow.step.id";
        public static final String WORKFLOW_STEP_NAME = "workflow.step.name";
        public static final String WORKFLOW_STEP_OWNER_AGENT = "workflow.step.owner_agent";
        public static final String WORKFLOW_STEP_STATUS = "workflow.step.status";
        public static final String WORKFLOW_TYPE = "workflow.type";
        private Attribute() {}
    }
    private SignalNames() {}
}
