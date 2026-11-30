package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.results.entity.Sheet;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** B8: coursework sent from Assessments shows its source, and typing or uploading over it is refused until the source changes. */
class CaSourceTest {

    @Test
    void courseworkFromAssessmentsIsLabelledAndNotTypedOver() {
        Sheet sheet = new Sheet();
        sheet.setCourseCode("CSC 201");
        sheet.setCaSource(Sheet.CaSource.COURSEWORK);

        assertThat(SheetService.caSourceLabel(Sheet.CaSource.COURSEWORK)).isEqualTo("From assessments");
        assertThatThrownBy(() -> SheetService.requireCaNotFromAssessments(sheet))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("CSC 201 comes from Assessments")
                .hasMessageContaining("change the coursework source to Typed first");
    }

    @Test
    void typedOrUploadedCourseworkCanBeTyped() {
        Sheet sheet = new Sheet();
        sheet.setCourseCode("CSC 201");
        sheet.setCaSource(Sheet.CaSource.TYPED);

        SheetService.requireCaNotFromAssessments(sheet);

        assertThat(SheetService.caSourceLabel(Sheet.CaSource.TYPED)).isEqualTo("Typed");
        assertThat(SheetService.caSourceLabel(Sheet.CaSource.UPLOADED)).isEqualTo("Uploaded");
    }
}
