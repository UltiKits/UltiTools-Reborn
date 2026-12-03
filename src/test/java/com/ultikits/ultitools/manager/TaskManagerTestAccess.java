package com.ultikits.ultitools.manager;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.TaskState;
import java.lang.reflect.Field;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.mockito.stubbing.Answer;

/** Annotation-handle inspection: physical Paper deliveries are not annotation registrations. */
public final class TaskManagerTestAccess {
    private TaskManagerTestAccess() {
        // Test-only static inspection helper.
    }

    public static TaskManager mockWithHostScheduler() {
        TaskManager manager = mock(TaskManager.class);
        when(manager.schedulerFor(any(), any())).thenReturn(mock(Scheduler.class));
        return manager;
    }

    public static void failHostRegistration(TaskManager manager, ExternalPluginAdapter adapter, RuntimeException failure) {
        doThrow(failure).when(manager).registerScheduledMethods(
                argThat((ConfigOwner owner) -> owner.key() == adapter), any());
    }

    public static void onHostRetirement(TaskManager manager, Object ownerToken, Answer<?> answer) {
        doAnswer(answer).when(manager).cancelAll(ownerToken);
    }

    public static void verifyHostRetirement(TaskManager manager, Object ownerToken) {
        verify(manager).cancelAll(ownerToken);
    }

    @SuppressWarnings({"unchecked", "PMD.AvoidAccessibilityAlteration"})
    public static Set<TaskHandle> activeHandles(TaskManager manager) {
        try {
            Set<TaskHandle> handles = new LinkedHashSet<>();
            Field literals = TaskManager.class.getDeclaredField("scheduledTasks");
            literals.setAccessible(true);
            Map<Scheduler, List<TaskHandle>> registered = (Map<Scheduler, List<TaskHandle>>) literals.get(manager);
            registered.values().forEach(handles::addAll);
            Field bindings = TaskManager.class.getDeclaredField("boundTasks");
            bindings.setAccessible(true);
            Map<?, List<TaskManager.BoundTask>> bound = (Map<?, List<TaskManager.BoundTask>>) bindings.get(manager);
            bound.values().forEach(tasks -> tasks.forEach(task -> handles.add(task.task)));
            handles.removeIf(task -> task.state() != TaskState.SCHEDULED && task.state() != TaskState.RUNNING);
            return handles;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
