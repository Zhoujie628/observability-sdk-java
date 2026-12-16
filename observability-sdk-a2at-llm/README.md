# A2A-T LLM usage integration

`ObservedLlmClient` wraps an A2A-T `LLMClient` and optionally passes complete, non-negative input and output usage to a listener for correlation with an A2A span. It does not record Agent token metrics. The caller must associate usage with the appropriate span and its lifecycle.

The wrapper preserves the provider response and propagates provider errors. Listener errors are ignored. If either usage direction is missing or negative, the listener is not called. The constructor retains its existing arguments for compatibility.

This is an independent Maven module. Install the root SDK first, then run `mvn -B -ntp clean verify` in this directory.
