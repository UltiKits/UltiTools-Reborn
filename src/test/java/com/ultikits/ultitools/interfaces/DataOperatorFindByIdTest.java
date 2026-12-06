package com.ultikits.ultitools.interfaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import org.junit.jupiter.api.Test;

class DataOperatorFindByIdTest {
    @Test
    void findById_returnsPresentOrEmpty() {
        @SuppressWarnings("unchecked")
        DataOperator<Entity> operator = (DataOperator<Entity>) mock(DataOperator.class, CALLS_REAL_METHODS);
        Entity entity = new Entity();
        when(operator.getById("id")).thenReturn(entity);
        when(operator.getById("missing")).thenReturn(null);

        assertThat(operator.findById("id")).containsSame(entity);
        assertThat(operator.findById("missing")).isEmpty();
        assertThat(operator.findById(null)).isEmpty();
    }

    private static final class Entity extends BaseDataEntity<String> {
    }
}
