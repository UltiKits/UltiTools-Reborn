package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

import com.ultikits.ultitools.context.BeanRegistry;
import com.ultikits.ultitools.context.SimpleContainer;
import org.junit.jupiter.api.Test;

class UltiToolsPluginBeanRegistryTest {
    @Test
    void moduleRegistryIsNullBeforeItsContainerIsSet() {
        UltiToolsPlugin module = mock(UltiToolsPlugin.class, CALLS_REAL_METHODS);
        assertThat(module.getBeanRegistry()).isNull();
    }

    @Test
    @SuppressWarnings("removal")
    void moduleRegistryUsesTheExistingModuleContainer() {
        SimpleContainer context = new SimpleContainer();
        try {
            UltiToolsPlugin module = mock(UltiToolsPlugin.class, CALLS_REAL_METHODS);
            module.setContext(context);

            BeanRegistry registry = module.getBeanRegistry();
            registry.registerBean(ModuleBean.class, "module value");

            ModuleBean bean = registry.getBean(ModuleBean.class);
            assertThat(bean).isEqualTo(new ModuleBean("module value"));
            assertThat(module.getContext().getBean(ModuleBean.class)).isSameAs(bean);
        } finally {
            context.close();
        }
    }

    public record ModuleBean(String value) {}
}
