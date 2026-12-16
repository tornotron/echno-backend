package org.tornotron.echno_backend.modules.assistant.llm;

import java.util.List;

/** Vectors returned by an embeddings batch call, along with the token count the endpoint reported. */
public record EmbeddingResponse(List<float[]> vectors, int totalTokens) {

    public EmbeddingResponse {
        vectors = vectors == null ? List.of() : List.copyOf(vectors);
    }
}
