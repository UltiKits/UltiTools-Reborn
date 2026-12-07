package com.ultikits.ultitools.kotlin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ultikits.testfixtures.kotlin.constructors.KotlinAmbiguousAutowiredComponent;
import com.ultikits.testfixtures.kotlin.constructors.KotlinAutowiredConstructorComponent;
import com.ultikits.testfixtures.kotlin.constructors.KotlinDefaultedParam;
import com.ultikits.testfixtures.kotlin.constructors.KotlinDependency;
import com.ultikits.testfixtures.kotlin.constructors.KotlinExplicitArgumentsComponent;
import com.ultikits.testfixtures.kotlin.constructors.KotlinMultipleConstructorsComponent;
import com.ultikits.testfixtures.kotlin.constructors.KotlinMultipleUnresolvableComponent;
import com.ultikits.testfixtures.kotlin.constructors.KotlinNoArgPreferenceComponent;
import com.ultikits.testfixtures.kotlin.constructors.KotlinPartialDefaultsComponent;
import com.ultikits.testfixtures.kotlin.constructors.KotlinUnresolvableComponent;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ContainerException;

@DisplayName("Kotlin constructor selection")
class KotlinConstructorSelectionTest {

    private SimpleContainer container;
    private final List<LogRecord> warnings = new ArrayList<>();
    private Handler warningHandler;

    @BeforeEach
    void setUp() {
        container = new SimpleContainer();
        warnings.clear();
        warningHandler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                    warnings.add(record);
                }
            }

            @Override
            public void flush() {
                // Nothing buffered.
            }

            @Override
            public void close() {
                // Nothing to release.
            }
        };
        Logger.getLogger(SimpleContainer.class.getName()).addHandler(warningHandler);
    }

    @AfterEach
    void tearDown() {
        Logger.getLogger(SimpleContainer.class.getName()).removeHandler(warningHandler);
    }

    @Test
    @DisplayName("the default-argument bridge constructor is never selected")
    void defaultArgumentBridgeIsIgnored() {
        container.registerType(KotlinDependency.class, new KotlinDependency("resolved"));
        container.registerType(KotlinDefaultedParam.class, new KotlinDefaultedParam("extra"));
        container.registerBean(KotlinPartialDefaultsComponent.class);

        KotlinPartialDefaultsComponent bean = container.getBean(KotlinPartialDefaultsComponent.class);

        assertThat(bean).isNotNull();
        assertThat(bean.getDependency().getLabel()).isEqualTo("resolved");
        assertThat(bean.getExtra().getTag()).isEqualTo("extra");
    }

    @Test
    @DisplayName("a @Autowired constructor wins over the no-arg preference")
    void autowiredConstructorWins() {
        container.registerType(KotlinDependency.class, new KotlinDependency("autowired"));
        container.registerBean(KotlinAutowiredConstructorComponent.class);

        KotlinAutowiredConstructorComponent bean = container.getBean(KotlinAutowiredConstructorComponent.class);

        assertThat(bean.getDependency().getLabel()).isEqualTo("autowired");
        assertThat(bean.getConstructed()).isTrue();
    }

    @Test
    @DisplayName("a sole satisfiable constructor is chosen among several")
    void soleSatisfiableConstructorWins() {
        container.registerType(KotlinDependency.class, new KotlinDependency("only"));
        container.registerBean(KotlinMultipleConstructorsComponent.class);

        KotlinMultipleConstructorsComponent bean = container.getBean(KotlinMultipleConstructorsComponent.class);

        assertThat(bean.getValue()).isEqualTo("dependency");
        assertThat(bean.getDependency().getLabel()).isEqualTo("only");
    }

    @Test
    @DisplayName("several satisfiable constructors keep the widest choice with one WARNING")
    void ambiguousConstructorWarns() {
        container.registerType(KotlinDependency.class, new KotlinDependency("first"));
        container.registerType(String.class, "text");
        container.registerBean(KotlinMultipleConstructorsComponent.class);

        KotlinMultipleConstructorsComponent bean = container.getBean(KotlinMultipleConstructorsComponent.class);

        assertThat(bean.getValue())
                .as("both constructors are satisfiable and equally wide; either legacy choice is kept")
                .isIn("dependency", "text");
        assertThat(warnings)
                .anyMatch(record -> record.getMessage().contains("several satisfiable constructors")
                        && record.getMessage().contains("@Autowired"));
    }

    @Test
    @DisplayName("two @Autowired constructors fail with a declaration error")
    void multipleAutowiredConstructorsFail() {
        container.registerType(KotlinDependency.class, new KotlinDependency("dependency"));
        container.registerType(String.class, "text");
        container.registerBean(KotlinAmbiguousAutowiredComponent.class);

        assertThatThrownBy(() -> container.getBean(KotlinAmbiguousAutowiredComponent.class))
                .isInstanceOf(ContainerException.class)
                .hasMessageContaining("2 constructors annotated @Autowired")
                .hasMessageContaining(KotlinAmbiguousAutowiredComponent.class.getName())
                .hasMessageContaining("exactly one");
    }

    @Test
    @DisplayName("an unresolvable constructor names the missing type and the class")
    void unresolvableConstructorFailsWithDiagnosis() {
        container.registerBean(KotlinUnresolvableComponent.class);

        assertThatThrownBy(() -> container.getBean(KotlinUnresolvableComponent.class))
                .isInstanceOf(ContainerException.class)
                .hasMessageContaining("Cannot resolve constructor parameter")
                .hasMessageContaining("KotlinMissingDependency")
                .hasMessageContaining(KotlinUnresolvableComponent.class.getName());
    }

    @Test
    @DisplayName("an ambiguous class with no satisfiable constructor lists every candidate")
    void ambiguousButUnsatisfiableConstructorListsCandidates() {
        container.registerBean(KotlinMultipleUnresolvableComponent.class);

        assertThatThrownBy(() -> container.getBean(KotlinMultipleUnresolvableComponent.class))
                .isInstanceOf(ContainerException.class)
                .hasMessageContaining("Cannot resolve constructor parameter")
                .hasMessageContaining("candidates:")
                .hasMessageContaining("KotlinMultipleUnresolvableComponent")
                .hasMessageContaining("@Autowired");
    }

    @Test
    @DisplayName("explicit constructor arguments match the real Kotlin constructor")
    void explicitConstructorArgumentsMatchRealConstructor() {
        KotlinDependency dependency = new KotlinDependency("explicit");
        container.registerBean(KotlinExplicitArgumentsComponent.class, dependency, "name");

        KotlinExplicitArgumentsComponent bean = container.getBean(KotlinExplicitArgumentsComponent.class);

        assertThat(bean.getDependency()).isSameAs(dependency);
        assertThat(bean.getName()).isEqualTo("name");
    }

    @Test
    @DisplayName("a real no-arg constructor keeps winning beside a parameterized one")
    void noArgConstructorPreferenceIsPreserved() {
        container.registerType(KotlinDependency.class, new KotlinDependency("unused"));
        container.registerBean(KotlinNoArgPreferenceComponent.class);

        KotlinNoArgPreferenceComponent bean = container.getBean(KotlinNoArgPreferenceComponent.class);

        assertThat(bean.getConstructedBy()).isEqualTo("no-arg");
    }
}
