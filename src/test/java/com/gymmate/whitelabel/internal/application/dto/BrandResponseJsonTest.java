package com.gymmate.whitelabel.internal.application.dto;

import com.gymmate.shared.dto.ApiResponse;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** The brand is readable by members, so its JSON is exactly six public fields, always present. */
class BrandResponseJsonTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void holdsOnlyTheSixPublicBrandFields() {
        assertThat(Arrays.stream(BrandResponse.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("brandName", "logoUrl", "primaryColor", "secondaryColor", "supportEmail", "supportPhone");
    }

    @Test
    void serialisesEveryFieldEvenWhenNullInsideTheApiResponse() {
        JsonNode json = mapper.readTree(mapper.writeValueAsString(ApiResponse.success(BrandResponse.empty())));

        assertThat(json.get("success").asBoolean()).isTrue();
        JsonNode data = json.get("data");
        assertThat(data.propertyNames())
                .containsExactlyInAnyOrder("brandName", "logoUrl", "primaryColor", "secondaryColor", "supportEmail", "supportPhone");
        data.properties().forEach(field -> assertThat(field.getValue().isNull()).as(field.getKey()).isTrue());
    }
}
