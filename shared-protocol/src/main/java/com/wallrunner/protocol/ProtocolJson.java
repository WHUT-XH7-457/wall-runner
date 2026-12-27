package com.wallrunner.protocol;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

final class ProtocolJson {
    private static final ObjectMapper SHARED = build();

    private ProtocolJson() {}

    static ObjectMapper mapper() { return SHARED; }

    static ObjectMapper build() {
        StreamReadConstraints constraints = StreamReadConstraints.builder()
                .maxNestingDepth(ProtocolLimits.MAX_JSON_DEPTH)
                .maxStringLength(ProtocolLimits.MAX_JSON_STRING_CHARS)
                .maxNumberLength(32)
                .build();
        JsonFactory factory = new JsonFactory();
        factory.setStreamReadConstraints(constraints);
        ObjectMapper mapper = new JsonMapper(factory);
        mapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        mapper.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS);
        mapper.disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
        mapper.setSerializationInclusion(JsonInclude.Include.NON_NULL);
        return mapper;
    }
}
