package com.ultikits.ultitools;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.Handle;
import net.bytebuddy.jar.asm.Label;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;

/**
 * The panel responder registry must exist before any module loads, and must never be replaced while
 * the framework is enabled (Phase 20.4, C42). A module may claim a panel responder from
 * {@code registerSelf()} or a {@code @PostConstruct} method; {@code PluginManager} attributes that
 * claim to the loading module only when {@link UltiTools#getPanelResponderRegistry()} is not
 * {@code null}, and a registry created after module loading would also drop every claim made
 * before it.
 *
 * <p>{@link UltiTools#onEnable()} cannot run in a unit test: it needs a live Bukkit server, a data
 * store, the module folder and the cloud login. What can be checked is the artefact that decides
 * the order — the compiled {@code UltiTools} class. This test reads it with the ASM copy ByteBuddy
 * ships (already on the test class path), walks {@code onEnable} in instruction order, and follows
 * each call to a method declared in {@code UltiTools} one level deep, which is where every start-up
 * step lives ({@code initDataStore}, {@code initPluginModules}, {@code initWebSocketManagers}, ...).
 * It then checks where the {@code PanelResponderRegistry} constructor runs relative to module
 * loading. Positive controls assert that the walk finds the module-loading and WebSocket-manager
 * calls at all, so a rename fails loudly instead of letting the order checks pass vacuously.
 */
@DisplayName("UltiTools start-up order: the panel responder registry exists before modules load (C42)")
class UltiToolsStartupOrderTest {

    private static final String ULTITOOLS = "com/ultikits/ultitools/UltiTools";
    private static final String REGISTRY = "com/ultikits/ultitools/websocket/PanelResponderRegistry";
    private static final String REGISTRY_FIELD = "panelResponderRegistry";
    private static final String LEGACY_NOTICE = "com/ultikits/ultitools/utils/LegacyLangFolderNotice";

    /** Every method of the compiled UltiTools class, by name plus descriptor, with its events in order. */
    private static Map<String, List<Event>> methods;

    @BeforeAll
    static void readCompiledClass() throws IOException {
        methods = readMethods();
    }

    @Test
    @DisplayName("positive control: the walk over onEnable finds the module-loading and WebSocket-manager calls")
    void walkFindsModuleLoadingAndWebSocketManagerCalls() {
        List<Event> walk = onEnableWalk();

        assertThat(indexOfCall(walk, "initDependencies")).as("onEnable calls initDependencies").isNotNegative();
        assertThat(indexOfCall(walk, "initPluginModules")).as("onEnable calls initPluginModules").isNotNegative();
        assertThat(indexOfCall(walk, "initWebSocketManagers")).as("onEnable calls initWebSocketManagers")
                .isNotNegative();
        assertThat(findMethod("initWebSocketManagers")).as("UltiTools declares initWebSocketManagers").isNotEmpty();
    }

    @Test
    @DisplayName("the registry is constructed after the dependency check and before initPluginModules")
    void registryIsConstructedBeforeModulesLoad() {
        List<Event> walk = onEnableWalk();
        int dependencies = indexOfCall(walk, "initDependencies");
        int modules = indexOfCall(walk, "initPluginModules");
        int construction = indexOfConstruction(walk);

        assertThat(modules).as("onEnable calls initPluginModules").isNotNegative();
        assertThat(construction).as("onEnable (one call level deep) constructs the PanelResponderRegistry")
                .isNotNegative();
        assertThat(construction)
                .as("PanelResponderRegistry constructed at %s must run before initPluginModules at %s",
                        walk.get(construction), walk.get(modules))
                .isLessThan(modules);
        assertThat(construction)
                .as("PanelResponderRegistry constructed at %s must run after initDependencies at %s, so an"
                        + " early return creates nothing", walk.get(construction), walk.get(dependencies))
                .isGreaterThan(dependencies);
    }

    @Test
    @DisplayName("declared plugin loaders are registered before any module is discovered")
    void declaredDependencyLoadersAreRegisteredBeforeModulesLoad() {
        List<Event> walk = onEnableWalk();
        int dependencies = indexOfCall(walk, "registerModuleDependencyLoaders");
        int modules = indexOfCall(walk, "initPluginModules");

        assertThat(dependencies).as("onEnable directly registers declared plugin loaders").isNotNegative();
        assertThat(modules).as("onEnable directly loads modules").isNotNegative();
        assertThat(dependencies).as("dependency visibility must exist before module discovery").isLessThan(modules);
    }

    @Test
    @DisplayName("missing settings are added once, after the language is known and before the data store is opened")
    void missingSettingsAreAddedBeforeTheStoreOpens() {
        List<Event> walk = onEnableWalk();
        int settings = indexOfCall(walk, "migrateCapabilitiesConfig");

        assertThat(walk.stream().filter(event -> event.isOwnCall() && "onEnable".equals(event.method)
                && "migrateCapabilitiesConfig".equals(event.name))).hasSize(1);
        assertThat(settings).isGreaterThan(indexOfCall(walk, "initializeTextFallback"))
                .isLessThan(indexOfCall(walk, "initDataStore"));
    }

    @Test
    @DisplayName("data snapshots start once the data store is chosen, before anything can open a data file")
    void dataIsSavedBeforeModulesLoad() {
        List<Event> walk = onEnableWalk();
        int snapshots = walk.indexOf(walk.stream().filter(event -> event.owner.endsWith("/manager/DataSnapshots")
                && "start".equals(event.name)).findFirst().orElseThrow());

        assertThat(snapshots).isGreaterThan(indexOfCall(walk, "initDataStore"))
                .isLessThan(indexOfCall(walk, "initPluginModules"));
        assertThat(walk.subList(0, snapshots)).as("nothing before it creates a plugin manager")
                .noneMatch(event -> event.owner.endsWith("/manager/PluginManager"));
    }

    @Test
    @DisplayName("UltiTools constructs the registry at exactly one place and assigns the field at exactly one place")
    void registryIsConstructedAndAssignedAtExactlyOnePlace() {
        List<Event> constructions = new ArrayList<>();
        List<Event> assignments = new ArrayList<>();
        for (List<Event> events : methods.values()) {
            for (Event event : events) {
                if (event.isRegistryConstruction()) {
                    constructions.add(event);
                }
                if (event.isRegistryAssignment()) {
                    assignments.add(event);
                }
            }
        }

        assertThat(constructions).as("PanelResponderRegistry construction sites in UltiTools").hasSize(1);
        assertThat(assignments).as("assignments of UltiTools.panelResponderRegistry").hasSize(1);
        assertThat(assignments.get(0).method).as("the assignment sits in the constructing method")
                .isEqualTo(constructions.get(0).method);
    }

    @Test
    @DisplayName("initWebSocketManagers neither constructs the registry nor assigns the field")
    void initWebSocketManagersLeavesTheRegistryAlone() {
        List<Event> events = findMethod("initWebSocketManagers");

        assertThat(events).as("UltiTools declares initWebSocketManagers").isNotEmpty();
        assertThat(events).as("initWebSocketManagers must not construct a PanelResponderRegistry")
                .noneMatch(Event::isRegistryConstruction);
        assertThat(events).as("initWebSocketManagers must not assign panelResponderRegistry")
                .noneMatch(Event::isRegistryAssignment);
    }

    @Test
    @DisplayName("the command listener is installed once in enable before startup tasks can accept commands")
    void commandListenerIsInstalledOnceDuringEnable() {
        List<Event> walk = onEnableWalk();
        List<Event> installations = walk.stream()
                .filter(event -> "com/ultikits/ultitools/manager/CommandManager".equals(event.owner)
                        && "registerInternalListeners".equals(event.name)).toList();

        assertThat(installations).as("onEnable installs the command listener through the real manager").hasSize(1);
        int installation = walk.indexOf(installations.getFirst());
        int commands = indexOfCall(walk, "registerCommands");
        int startupTasks = indexOfCall(walk, "scheduleStartupMessages");
        assertThat(commands).as("the existing core command registration stays before listeners").isNotNegative();
        assertThat(startupTasks).as("the existing startup task scheduling remains in enable").isNotNegative();
        assertThat(installation).isGreaterThan(commands).isLessThan(startupTasks);
        assertThat(installations.getFirst().method).isEqualTo("onEnable");
    }

    @Test
    void legacyLangNoticeRunsOnceOnlyOnEnableAfterLocaleInitialization() throws Exception {
        List<Event> enable = findMethod("onEnable");
        List<Event> reload = findMethod("reloadPluginsAndReport");
        List<Event> notices = methods.values().stream().flatMap(List::stream)
                .filter(event -> isLegacyNotice(event.owner, event.name))
                .toList();

        assertThat(reload).as("compiled full reload exists").isNotEmpty();
        assertThat(reload).anyMatch(event -> event.isOwnCall() && "initializeTextFallback".equals(event.name));
        assertThat(notices).as("the notice has exactly one call site in UltiTools").hasSize(1);
        assertThat(notices.getFirst().method).isEqualTo("onEnable");
        assertThat(legacyNoticeCallers()).as("notice references in all compiled production classes")
                .containsExactly(ULTITOOLS + ".onEnable()V");
        Event localeInit = enable.stream().filter(Event::isOwnCall)
                .filter(event -> "initializeTextFallback".equals(event.name)).findFirst().orElseThrow();
        assertThat(enable.indexOf(notices.getFirst())).isGreaterThan(enable.indexOf(localeInit))
                .isLessThan(enable.stream().filter(event -> "reportContent".equals(event.name))
                        .mapToInt(enable::indexOf).findFirst().orElseThrow());
    }

    private static List<String> legacyNoticeCallers() throws Exception {
        Path classes = Path.of(UltiTools.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<String> callers = new ArrayList<>();
        try (var files = Files.walk(classes)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".class")).toList()) {
                try (InputStream input = Files.newInputStream(file)) {
                    ClassReader reader = new ClassReader(input);
                    reader.accept(new ClassVisitor(Opcodes.ASM9) {
                        @Override
                        public MethodVisitor visitMethod(int access, String name, String descriptor,
                                String signature, String[] exceptions) {
                            String caller = reader.getClassName() + "." + name + descriptor;
                            return new MethodVisitor(Opcodes.ASM9) {
                                @Override
                                public void visitMethodInsn(int opcode, String owner, String callee,
                                        String calleeDescriptor, boolean isInterface) {
                                    recordLegacyNotice(owner, callee);
                                }

                                @Override
                                public void visitInvokeDynamicInsn(String name, String descriptor,
                                        Handle bootstrap, Object... arguments) {
                                    for (Object argument : arguments) {
                                        if (argument instanceof Handle handle) {
                                            recordLegacyNotice(handle.getOwner(), handle.getName());
                                        }
                                    }
                                }

                                private void recordLegacyNotice(String owner, String callee) {
                                    if (isLegacyNotice(owner, callee)) {
                                        callers.add(caller);
                                    }
                                }
                            };
                        }
                    }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                }
            }
        }
        return callers;
    }

    private static boolean isLegacyNotice(String owner, String name) {
        return LEGACY_NOTICE.equals(owner) && "report".equals(name);
    }

    // ---- compiled-class walk ----

    /** onEnable's events with each call to a method declared in UltiTools expanded one level deep. */
    private static List<Event> onEnableWalk() {
        List<Event> onEnable = methods.get("onEnable()V");
        assertThat(onEnable).as("compiled UltiTools declares onEnable()V").isNotNull().isNotEmpty();
        List<Event> walk = new ArrayList<>();
        for (Event event : onEnable) {
            walk.add(event);
            if (event.isOwnCall()) {
                List<Event> callee = methods.get(event.name + event.desc);
                if (callee != null) {
                    walk.addAll(callee);
                }
            }
        }
        return walk;
    }

    private static List<Event> findMethod(String name) {
        for (Map.Entry<String, List<Event>> entry : methods.entrySet()) {
            if (entry.getKey().startsWith(name + "(")) {
                return entry.getValue();
            }
        }
        return Collections.emptyList();
    }

    private static int indexOfCall(List<Event> walk, String name) {
        for (int i = 0; i < walk.size(); i++) {
            Event event = walk.get(i);
            if (event.isOwnCall() && event.name.equals(name) && "onEnable".equals(event.method)) {
                return i;
            }
        }
        return -1;
    }

    private static int indexOfConstruction(List<Event> walk) {
        for (int i = 0; i < walk.size(); i++) {
            if (walk.get(i).isRegistryConstruction()) {
                return i;
            }
        }
        return -1;
    }

    private static Map<String, List<Event>> readMethods() throws IOException {
        final Map<String, List<Event>> result = new LinkedHashMap<>();
        ClassLoader loader = UltiToolsStartupOrderTest.class.getClassLoader();
        try (InputStream in = loader.getResourceAsStream(ULTITOOLS + ".class")) {
            assertThat(in).as("compiled %s.class on the test class path", ULTITOOLS).isNotNull();
            new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, final String name, String desc, String signature,
                        String[] exceptions) {
                    final List<Event> events = new ArrayList<>();
                    result.put(name + desc, events);
                    return new MethodVisitor(Opcodes.ASM9) {
                        private int line = -1;

                        @Override
                        public void visitLineNumber(int lineNumber, Label start) {
                            line = lineNumber;
                        }

                        @Override
                        public void visitMethodInsn(int opcode, String owner, String callee, String calleeDesc,
                                boolean isInterface) {
                            events.add(new Event(name, line, opcode, owner, callee, calleeDesc));
                        }

                        @Override
                        public void visitFieldInsn(int opcode, String owner, String field, String fieldDesc) {
                            events.add(new Event(name, line, opcode, owner, field, fieldDesc));
                        }
                    };
                }
            }, ClassReader.SKIP_FRAMES);
        }
        return result;
    }

    /** One method call or field access inside a method of UltiTools, with its source line. */
    private static final class Event {
        private final String method;
        private final int line;
        private final int opcode;
        private final String owner;
        private final String name;
        private final String desc;

        Event(String method, int line, int opcode, String owner, String name, String desc) {
            this.method = method;
            this.line = line;
            this.opcode = opcode;
            this.owner = owner;
            this.name = name;
            this.desc = desc;
        }

        boolean isOwnCall() {
            return (opcode == Opcodes.INVOKESPECIAL || opcode == Opcodes.INVOKEVIRTUAL
                    || opcode == Opcodes.INVOKESTATIC) && ULTITOOLS.equals(owner) && !"<init>".equals(name);
        }

        boolean isRegistryConstruction() {
            return opcode == Opcodes.INVOKESPECIAL && REGISTRY.equals(owner) && "<init>".equals(name);
        }

        boolean isRegistryAssignment() {
            return opcode == Opcodes.PUTFIELD && ULTITOOLS.equals(owner) && REGISTRY_FIELD.equals(name);
        }

        @Override
        public String toString() {
            return "UltiTools." + method + " line " + line + " (" + owner.substring(owner.lastIndexOf('/') + 1)
                    + "." + name + ")";
        }
    }
}
