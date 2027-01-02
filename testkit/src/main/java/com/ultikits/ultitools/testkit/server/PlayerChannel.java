package com.ultikits.ultitools.testkit.server;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.util.List;
import java.util.function.Consumer;

/**
 * Writes the class that gives a test player's in-memory channel an IP address. Paper before 26.3 casts
 * {@code channel.remoteAddress()} to one while a player logs in. The class has to remain a {@code LocalServerChannel},
 * which marks an in-memory connection, and Java source cannot override the narrower return type declared there.
 * Apart from the address it passes everything on to the channel it is created with.
 */
final class PlayerChannel {
    static final String NAME = PlayerChannel.class.getPackageName() + ".AddressedChannel";
    /** Java 21, which runs the oldest supported servers. */
    private static final int CLASS_VERSION = ClassFile.JAVA_21_VERSION;
    private static final ClassDesc SELF = ClassDesc.of(NAME);
    private static final ClassDesc SUPER = ClassDesc.of("io.netty.channel.local.LocalServerChannel");
    private static final ClassDesc CHANNEL = netty("Channel");
    private static final ClassDesc PIPELINE = netty("DefaultChannelPipeline");
    private static final ClassDesc KEY = ClassDesc.of("io.netty.util.AttributeKey");
    private static final ClassDesc ADDRESS = ClassDesc.of("java.net.SocketAddress");
    private static final MethodTypeDesc CONSTRUCTOR = MethodTypeDesc.of(ConstantDescs.CD_void, CHANNEL, ADDRESS);

    private PlayerChannel() {
    }

    static byte[] bytes() {
        return ClassFile.of().build(SELF, type -> {
            type.withVersion(CLASS_VERSION, 0).withFlags(AccessFlag.PUBLIC, AccessFlag.FINAL, AccessFlag.SUPER).withSuperclass(SUPER);
            type.withField("channel", CHANNEL, ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL);
            type.withField("address", ADDRESS, ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL);
            // Netty's constructor already calls the methods below, so the fields are set first.
            method(type, ConstantDescs.INIT_NAME, CONSTRUCTOR, code -> code.aload(0).aload(1).putfield(SELF, "channel", CHANNEL)
                    .aload(0).aload(2).putfield(SELF, "address", ADDRESS)
                    .aload(0).invokespecial(SUPER, ConstantDescs.INIT_NAME, ConstantDescs.MTD_void).return_());
            method(type, "remoteAddress", MethodTypeDesc.of(ADDRESS), code ->
                    code.aload(0).getfield(SELF, "address", ADDRESS).areturn());
            // Netty writes, flushes and closes through the pipeline.
            method(type, "newChannelPipeline", MethodTypeDesc.of(PIPELINE), code -> channel(code)
                    .invokeinterface(CHANNEL, "pipeline", MethodTypeDesc.of(netty("ChannelPipeline"))).checkcast(PIPELINE).areturn());
            pass(type, "localAddress", MethodTypeDesc.of(ADDRESS));
            pass(type, "parent", MethodTypeDesc.of(CHANNEL));
            pass(type, "eventLoop", MethodTypeDesc.of(netty("EventLoop")));
            pass(type, "config", MethodTypeDesc.of(netty("ChannelConfig")));
            pass(type, "metadata", MethodTypeDesc.of(netty("ChannelMetadata")));
            pass(type, "unsafe", MethodTypeDesc.of(netty("Channel$Unsafe")));
            pass(type, "closeFuture", MethodTypeDesc.of(netty("ChannelFuture")));
            pass(type, "attr", MethodTypeDesc.of(ClassDesc.of("io.netty.util.Attribute"), KEY));
            pass(type, "hasAttr", MethodTypeDesc.of(ConstantDescs.CD_boolean, KEY));
            for (String state : List.of("isOpen", "isRegistered", "isActive", "isWritable")) {
                pass(type, state, MethodTypeDesc.of(ConstantDescs.CD_boolean));
            }
        });
    }

    private static void pass(ClassBuilder type, String name, MethodTypeDesc signature) {
        method(type, name, signature, code -> {
            channel(code);
            if (signature.parameterCount() > 0) {
                code.aload(1);
            }
            code.invokeinterface(CHANNEL, name, signature)
                    .return_(TypeKind.from(signature.returnType()));
        });
    }

    private static CodeBuilder channel(CodeBuilder code) {
        return code.aload(0).getfield(SELF, "channel", CHANNEL);
    }

    private static void method(ClassBuilder type, String name, MethodTypeDesc signature, Consumer<CodeBuilder> body) {
        type.withMethodBody(name, signature, ClassFile.ACC_PUBLIC, body::accept);
    }

    private static ClassDesc netty(String name) {
        return ClassDesc.of("io.netty.channel." + name);
    }
}
