package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.manager.DataScope;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

class StoppedFrameworkAccessTest {
    @Test
    void moduleAndExternalDataAccessReportTheStoppedFramework() {
        var module = mock(UltiToolsPlugin.class, CALLS_REAL_METHODS);
        module.setDataScope(mock(DataScope.class));
        var external = mock(JavaPlugin.class);
        try (var framework = mockStatic(UltiTools.class)) {
            framework.when(UltiTools::getInstance).thenReturn(null);

            assertThatIllegalStateException().isThrownBy(() -> module.getDataOperator(FixtureEntity.class))
                    .withMessage("UltiTools is not loaded");
            assertThatIllegalStateException().isThrownBy(() -> UltiToolsAPI.getDataOperator(external, FixtureEntity.class))
                    .withMessage("UltiTools is not running");
        }
    }

    @Test
    void pendingAccessAndUninstallReportTheStoppedFramework() {
        try (var framework = mockStatic(UltiTools.class)) {
            framework.when(UltiTools::getInstance).thenReturn(null);

            assertThatIllegalStateException().isThrownBy(PluginInstallUtils::pendingChanges)
                    .withMessage("UltiTools is not running");
            var result = PluginInstallUtils.requestUninstall("Demo", mock(ConsoleCommandSender.class));
            assertThat(result.queued()).isFalse();
            assertThat(result.replies()).singleElement().extracting(PluginInstallUtils.PendingReply::key)
                    .isEqualTo(UpmKeys.UNINSTALL_NOT_RECORDED);
        }
    }

    private static final class FixtureEntity extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
    }
}
