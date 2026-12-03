package me.piitex.engine.packager;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.attribute.ConstantValueAttribute;
import java.lang.classfile.attribute.SourceFileAttribute;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Rewrites a jar so its string literals cannot be read out of its class files. This is a deterrent, not secure storage:
 * the code that decrypts them ships with the app.
 * <p>
 * Each literal becomes a dynamic constant (Java 11 class files and later) that {@link StringDecoder} decrypts on first
 * use. That covers literals in code, {@code static final String} constants, and the fixed text of string concatenations.
 * Annotation values, names of classes and members, and resource files stay readable.
 */
final class StringEncryptor {
    /** Dynamic constants came with Java 11. */
    private static final int FIRST_CLASS_VERSION = 55;
    /** A constant pool string holds 65535 bytes and an encrypted char takes up to three. */
    private static final int CHUNK = 16000;

    private static final ClassDesc CD_STRINGS = ConstantDescs.CD_String.arrayType();

    /**
     * @param classes the classes that were rewritten
     * @param strings the encrypted constants, counted once per class that uses them
     * @param tooOld  classes left as they were because their class files predate Java 11
     */
    record Result(int classes, int strings, List<String> tooOld) {
    }

    private final SecureRandom random = new SecureRandom();

    private StringEncryptor() {
    }

    /**
     * Writes an encrypted copy of {@code jar} to {@code output}.
     *
     * @param classpath every jar of the app, to look up the classes the rewritten code refers to
     */
    static Result encrypt(Path jar, Path output, List<Path> classpath) throws IOException {
        List<ZipFile> libraries = new ArrayList<>();
        try (ZipFile in = new ZipFile(jar.toFile())) {
            libraries.add(in);
            for (Path library : classpath) libraries.add(new ZipFile(library.toFile()));
            return new StringEncryptor().rewrite(in, jar, output, resolver(libraries));
        } finally {
            for (ZipFile library : libraries) library.close();
        }
    }

    private Result rewrite(ZipFile in, Path jar, Path output, ClassHierarchyResolver resolver) throws IOException {
        List<? extends ZipEntry> entries = in.stream().toList();
        for (ZipEntry entry : entries) {
            String name = entry.getName().toUpperCase(Locale.ROOT);
            if (name.startsWith("META-INF/") && name.endsWith(".SF")) {
                throw new IOException(jar.getFileName() + " is signed, and encrypting its strings would break the signature. Package an unsigned jar.");
            }
        }
        ClassDesc decoder = decoderName(entries);

        // A new constant pool, or the plain strings would stay behind in the old one, unused but readable.
        ClassFile classFile = ClassFile.of(ClassFile.ConstantPoolSharingOption.NEW_POOL,
                ClassFile.ClassHierarchyResolverOption.of(resolver));

        int classes = 0;
        int strings = 0;
        List<String> tooOld = new ArrayList<>();
        try (OutputStream file = Files.newOutputStream(output); ZipOutputStream out = new ZipOutputStream(file)) {
            for (ZipEntry entry : entries) {
                byte[] bytes;
                try (InputStream stream = in.getInputStream(entry)) {
                    bytes = stream.readAllBytes();
                }
                if (isClass(entry.getName())) {
                    try {
                        ClassModel model = classFile.parse(bytes);
                        if (hasStrings(model)) {
                            if (model.majorVersion() < FIRST_CLASS_VERSION) {
                                tooOld.add(entry.getName());
                            } else {
                                Rewrite rewrite = new Rewrite(decoder, model);
                                bytes = classFile.transformClass(model, rewrite);
                                classes++;
                                strings += rewrite.constants.size();
                            }
                        }
                    } catch (IllegalArgumentException e) {
                        // Shipping the class readable without a word would be worse than stopping.
                        throw new IOException("Could not encrypt the strings of " + entry.getName() + " in " + jar.getFileName() + ": " + e.getMessage(), e);
                    }
                }
                write(out, entry.getName(), entry.getTime(), bytes);
            }
            if (classes > 0) write(out, internalName(decoder) + ".class", System.currentTimeMillis(), decoderClass(decoder));
        }
        return new Result(classes, strings, tooOld);
    }

    private static boolean isClass(String entry) {
        return entry.endsWith(".class") && !entry.endsWith("module-info.class") && !entry.endsWith("package-info.class");
    }

    private static boolean hasStrings(ClassModel model) {
        for (FieldModel field : model.fields()) {
            if (constantString(field) != null) return true;
        }
        for (MethodModel method : model.methods()) {
            if (method.code().isEmpty()) continue;
            for (CodeElement element : method.code().get()) {
                if (element instanceof ConstantInstruction.LoadConstantInstruction load
                        && load.constantEntry() instanceof StringEntry string && !string.stringValue().isEmpty()) return true;
                if (element instanceof InvokeDynamicInstruction dynamic
                        && dynamic.bootstrapArgs().stream().anyMatch(StringEncryptor::isSecret)) return true;
            }
        }
        return false;
    }

    /** The value of a field's {@code ConstantValue} string, or null. */
    private static String constantString(FieldModel field) {
        return field.findAttribute(Attributes.constantValue())
                .map(attribute -> attribute.constant() instanceof StringEntry string && !string.stringValue().isEmpty() ? string.stringValue() : null)
                .orElse(null);
    }

    /** Whether a bootstrap argument holds text. A concatenation recipe of nothing but placeholders does not. */
    private static boolean isSecret(ConstantDesc argument) {
        return argument instanceof String text && text.chars().anyMatch(c -> c != 1 && c != 2);
    }

    /** The rewrite of one class. */
    private final class Rewrite implements ClassTransform {
        private final ClassDesc decoder;
        private final ClassDesc owner;
        private final Map<String, DynamicConstantDesc<String>> constants = new HashMap<>();
        /** The static string constants, which now have to be assigned when the class initializes. */
        private final Map<String, String> fields = new LinkedHashMap<>();
        private boolean initializerSeen;

        Rewrite(ClassDesc decoder, ClassModel model) {
            this.decoder = decoder;
            this.owner = model.thisClass().asSymbol();
            for (FieldModel field : model.fields()) {
                String value = constantString(field);
                if (value != null && field.flags().has(AccessFlag.STATIC)) fields.put(field.fieldName().stringValue(), value);
            }
        }

        @Override
        public void accept(ClassBuilder builder, ClassElement element) {
            if (element instanceof FieldModel field && constantString(field) != null) {
                // An instance field's ConstantValue is ignored by the JVM, and its constructors assign it anyway.
                builder.transformField(field, (f, e) -> {
                    if (!(e instanceof ConstantValueAttribute)) f.with(e);
                });
            } else if (element instanceof MethodModel method) {
                boolean initializer = method.methodName().equalsString(ConstantDescs.CLASS_INIT_NAME);
                initializerSeen |= initializer;
                builder.transformMethod(method, MethodTransform.transformingCode(code(initializer)));
            } else {
                builder.with(element);
            }
        }

        @Override
        public void atEnd(ClassBuilder builder) {
            if (initializerSeen || fields.isEmpty()) return;
            builder.withMethodBody(ConstantDescs.CLASS_INIT_NAME, ConstantDescs.MTD_void, ClassFile.ACC_STATIC, code -> {
                assignFields(code);
                code.return_();
            });
        }

        private CodeTransform code(boolean initializer) {
            return new CodeTransform() {
                @Override
                public void atStart(CodeBuilder code) {
                    if (initializer) assignFields(code);
                }

                @Override
                public void accept(CodeBuilder code, CodeElement element) {
                    if (element instanceof ConstantInstruction.LoadConstantInstruction load
                            && load.constantEntry() instanceof StringEntry string && !string.stringValue().isEmpty()) {
                        code.loadConstant(hidden(string.stringValue()));
                    } else if (element instanceof InvokeDynamicInstruction dynamic
                            && dynamic.bootstrapArgs().stream().anyMatch(StringEncryptor::isSecret)) {
                        // The JVM resolves a dynamic constant before it hands it to the bootstrap, so this works for a
                        // concatenation's recipe as well as for its constants.
                        ConstantDesc[] arguments = dynamic.bootstrapArgs().stream()
                                .map(argument -> isSecret(argument) ? hidden((String) argument) : argument)
                                .toArray(ConstantDesc[]::new);
                        code.invokedynamic(DynamicCallSiteDesc.of(dynamic.bootstrapMethod(), dynamic.name().stringValue(),
                                dynamic.typeSymbol(), arguments));
                    } else {
                        code.with(element);
                    }
                }
            };
        }

        private void assignFields(CodeBuilder code) {
            fields.forEach((name, value) -> {
                code.loadConstant(hidden(value));
                code.putstatic(owner, name, ConstantDescs.CD_String);
            });
        }

        private DynamicConstantDesc<String> hidden(String value) {
            return constants.computeIfAbsent(value, text -> {
                long seed = random.nextLong();
                char[] encrypted = text.toCharArray();
                StringDecoder.scramble(seed, encrypted);
                List<ConstantDesc> arguments = new ArrayList<>();
                arguments.add(seed);
                for (int at = 0; at < encrypted.length; at += CHUNK) {
                    arguments.add(new String(encrypted, at, Math.min(CHUNK, encrypted.length - at)));
                }
                DirectMethodHandleDesc bootstrap = ConstantDescs.ofConstantBootstrap(decoder, "decode",
                        ConstantDescs.CD_String, ConstantDescs.CD_long, CD_STRINGS);
                return DynamicConstantDesc.ofNamed(bootstrap, "s", ConstantDescs.CD_String, arguments.toArray(ConstantDesc[]::new));
            });
        }
    }

    /** A name for the decoder that no entry has, in a package the jar already has, so it fits a named module too. */
    private ClassDesc decoderName(List<? extends ZipEntry> entries) {
        String folder = entries.stream().map(ZipEntry::getName)
                .filter(name -> isClass(name) && !name.startsWith("META-INF/"))
                .sorted()
                .findFirst()
                .map(name -> name.substring(0, name.lastIndexOf('/') + 1))
                .orElse("");
        while (true) {
            String name = folder + "S" + Integer.toHexString(random.nextInt() | 0x10000000);
            if (entries.stream().noneMatch(entry -> entry.getName().equalsIgnoreCase(name + ".class"))) return ClassDesc.ofInternalName(name);
        }
    }

    /** {@link StringDecoder} renamed, without what names its source. */
    private static byte[] decoderClass(ClassDesc name) throws IOException {
        byte[] bytes;
        try (InputStream in = StringEncryptor.class.getResourceAsStream("StringDecoder.class")) {
            if (in == null) throw new IOException("This packager is missing StringDecoder.class");
            bytes = in.readAllBytes();
        }
        ClassFile classFile = ClassFile.of(ClassFile.ConstantPoolSharingOption.NEW_POOL,
                ClassFile.DebugElementsOption.DROP_DEBUG, ClassFile.LineNumbersOption.DROP_LINE_NUMBERS);
        ClassDesc original = StringDecoder.class.describeConstable().orElseThrow();
        // Its calls to itself have to follow it to the new name.
        CodeTransform calls = (code, element) -> {
            if (element instanceof InvokeInstruction call && call.owner().asSymbol().equals(original)) {
                code.invoke(call.opcode(), name, call.name().stringValue(), call.typeSymbol(), call.isInterface());
            } else {
                code.with(element);
            }
        };
        ClassTransform renamed = ClassTransform.dropping(e -> e instanceof SourceFileAttribute)
                .andThen(ClassTransform.transformingMethodBodies(calls));
        return classFile.transformClass(classFile.parse(bytes), name, renamed);
    }

    private static String internalName(ClassDesc type) {
        String descriptor = type.descriptorString();
        return descriptor.substring(1, descriptor.length() - 1);
    }

    /** Finds superclasses and interfaces in the app's jars, then in the JDK, without loading any of the app's classes. */
    private static ClassHierarchyResolver resolver(List<ZipFile> jars) {
        return ClassHierarchyResolver.ofResourceParsing(type -> {
            String entry = internalName(type) + ".class";
            for (ZipFile jar : jars) {
                ZipEntry found = jar.getEntry(entry);
                if (found == null) continue;
                try {
                    return jar.getInputStream(found);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            return null;
        }).orElse(ClassHierarchyResolver.ofClassLoading(ClassLoader.getPlatformClassLoader())).cached();
    }

    private static void write(ZipOutputStream out, String name, long time, byte[] bytes) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        if (time >= 0) entry.setTime(time);
        out.putNextEntry(entry);
        out.write(bytes);
        out.closeEntry();
    }
}
