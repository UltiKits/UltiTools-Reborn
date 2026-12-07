package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.testfixtures.kotlin.constructors.KotlinPartialDefaultsComponent;
import com.ultikits.testfixtures.kotlin.entities.KotlinLateinitEntity;
import com.ultikits.testfixtures.kotlin.entities.KotlinObjectEntity;
import com.ultikits.testfixtures.kotlin.entities.KotlinPrimaryConstructorEntity;
import com.ultikits.testfixtures.kotlin.entities.KotlinValidEntity;
import com.ultikits.testfixtures.kotlin.entities.KotlinValEntity;
import com.ultikits.testfixtures.kotlinentities.JavaFinalColumnEntity;
import com.ultikits.ultitools.exceptions.DataAccessException;

@DisplayName("Kotlin entity shape validation at registration")
class KotlinEntityShapeTest {

    @TempDir
    Path tempDir;

    private DataScope scope(Class<?>... entities) {
        return new DataScope("KotlinEntityProbe", tempDir.toFile(), Set.of(entities));
    }

    @Test
    @DisplayName("a mutable Kotlin entity with a no-arg constructor is accepted")
    void supportedShapeIsAccepted() {
        assertThatCode(() -> scope(KotlinValidEntity.class, KotlinLateinitEntity.class))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("a val property is refused because updates cannot copy a final field")
    void valPropertyIsRefused() {
        assertThatThrownBy(() -> scope(KotlinValEntity.class))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining(KotlinValEntity.class.getName())
                .hasMessageContaining("'label'")
                .hasMessageContaining("'val'")
                .hasMessageContaining("'var'");
    }

    @Test
    @DisplayName("an entity without a no-arg constructor is refused")
    void missingNoArgConstructorIsRefused() {
        assertThatThrownBy(() -> scope(KotlinPrimaryConstructorEntity.class))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining(KotlinPrimaryConstructorEntity.class.getName())
                .hasMessageContaining("no no-arg constructor")
                .hasMessageContaining("Gson");
    }

    @Test
    @DisplayName("an object declaration is refused as an entity")
    void objectEntityIsRefused() {
        assertThatThrownBy(() -> scope(KotlinObjectEntity.class))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining(KotlinObjectEntity.class.getName())
                .hasMessageContaining("object");
    }

    @Test
    @DisplayName("every unsupported entity is named in one message")
    void allViolationsAreAggregated() {
        assertThatThrownBy(() -> scope(KotlinValEntity.class, KotlinPrimaryConstructorEntity.class))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining(KotlinValEntity.class.getName())
                .hasMessageContaining(KotlinPrimaryConstructorEntity.class.getName());
    }

    @Test
    @DisplayName("Java entities are not inspected, so an existing shape keeps working")
    void javaEntityIsNotInspected() {
        assertThatCode(() -> scope(JavaFinalColumnEntity.class)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("a Kotlin class without @Table is not an entity and is not inspected")
    void nonTableKotlinClassIsIgnored() {
        assertThatCode(() -> scope(KotlinPartialDefaultsComponent.class)).doesNotThrowAnyException();
    }
}
