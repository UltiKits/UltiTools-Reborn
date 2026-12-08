package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.context.BeanInstantiationExtension;
import com.ultikits.ultitools.context.PluginCodeSource;
import org.bukkit.Bukkit;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.jar.JarFile;
import java.util.logging.Level;

final class BeanInstantiationExtensions {
    private static final String DESCRIPTOR = "META-INF/services/" + BeanInstantiationExtension.class.getName();

    private BeanInstantiationExtensions() { }

    static List<BeanInstantiationExtension> discover(PluginCodeSource source, ClassLoader owner, String hostName) {
        if (source == null) {
            return List.of();
        }
        try {
            URL descriptor = readDescriptor(source);
            return descriptor == null ? List.of() : loadProviders(descriptor, owner, hostName);
        } catch (IOException failure) {
            warn(hostName, failure);
            return List.of();
        }
    }

    private static URL readDescriptor(PluginCodeSource source) throws IOException {
        if (source.isDirectory()) {
            var descriptor = source.path().resolve(DESCRIPTOR);
            try {
                return Files.readAttributes(descriptor, BasicFileAttributes.class).isRegularFile()
                        ? descriptor.toUri().toURL() : null;
            } catch (NoSuchFileException missing) {
                return null;
            }
        }
        try (var jar = new JarFile(source.path().toFile())) {
            var entry = jar.getJarEntry(DESCRIPTOR);
            if (entry == null || entry.isDirectory()) {
                return null;
            }
            String jarUri = source.path().toUri().toASCIIString().replace("!", "%21");
            return URI.create("jar:" + jarUri + "!/" + DESCRIPTOR).toURL();
        }
    }

    private static List<BeanInstantiationExtension> loadProviders(URL descriptor, ClassLoader owner, String hostName) {
        var scopedLoader = new ClassLoader(null) {
            @Override public Enumeration<URL> getResources(String name) {
                return DESCRIPTOR.equals(name) ? Collections.enumeration(List.of(descriptor)) : Collections.emptyEnumeration();
            }

            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                try {
                    Class<?> type = owner.loadClass(name);
                    if (resolve) {
                        resolveClass(type);
                    }
                    return type;
                } catch (LinkageError failure) {
                    throw new ServiceConfigurationError("Provider " + name + " could not be linked", failure);
                }
            }
        };
        var extensions = new ArrayList<BeanInstantiationExtension>();
        var providers = ServiceLoader.load(BeanInstantiationExtension.class, scopedLoader).iterator();
        while (true) {
            try {
                if (!providers.hasNext()) {
                    return extensions;
                }
                extensions.add(providers.next());
            } catch (ServiceConfigurationError failure) {
                warn(hostName, failure);
            }
        }
    }

    private static void warn(String hostName, Throwable failure) {
        Bukkit.getLogger().log(Level.WARNING,
                "Ignoring bean instantiation extension for '" + hostName + "': " + failure.getMessage(), failure);
    }
}
