package dev.scriptjava.internal;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.security.ProtectionDomain;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Tells VS Code which imports script.java adds to a script by itself, so that it shows no errors where they're missing. The part of
 * VS Code that knows Java is a program of its own, and it runs this before it starts. Its compiler has a list with the imports of each
 * file, and the usual ones go behind those. There's no other way to add some. It also knows that a script is disabled when its file
 * starts with -, and that this isn't part of the name.
 */
public final class EditorImports {
	private static final String LOOKUP = "org.eclipse.jdt.internal.compiler.lookup.";
	private static final String ORIGINAL = "$original";
	/** The classes of the compiler with what comes after some of their methods. It has the list after two of them, and the second one makes a new list. */
	private static final Map<String, Map<String, Consumer<CodeBuilder>>> CHANGES = Map.of(
			"org/eclipse/jdt/internal/compiler/lookup/CompilationUnitScope",
			Map.of("checkAndSetImports", Change::addImports, "faultInImports", Change::addImports),
			"org/eclipse/jdt/internal/compiler/ast/CompilationUnitDeclaration",
			Map.of("getMainTypeName", Change::leaveOutDash));

	private static final List<char[][]> PACKAGES = ScriptSource.WILDCARD_IMPORTS.stream().map(EditorImports::parts).toList();
	private static final List<char[][]> CLASSES = ScriptSource.SINGLE_IMPORTS.stream().map(EditorImports::parts).toList();
	private static final char[][] INHERITED = parts(ScriptSource.STATIC_IMPORT);
	/** The arrays themselves, to see which imports in a list come from here. */
	private static final Set<Object> OURS = Collections.newSetFromMap(new IdentityHashMap<>());

	static {
		OURS.addAll(PACKAGES);
		OURS.addAll(CLASSES);
		OURS.add(INHERITED);
	}

	private static final ClassValue<EditorImports> FOR_COMPILER = new ClassValue<>() {
		@Override
		protected EditorImports computeValue(Class<?> scope) {
			try {
				return new EditorImports(scope);
			} catch (ReflectiveOperationException e) {
				throw new IllegalStateException("This compiler is different", e);
			}
		}
	};

	private final Field imports;
	private final Field cache;
	private final Field itsPackage;
	private final Field file;
	private final Field packageLine;
	private final Field name;
	private final Field isWholePackage;
	private final Method find;
	private final Method exists;
	private final Method findInPackage;
	private final Method module;
	private final Method cached;
	private final Method keep;
	private final Constructor<?> newImport;
	private final Constructor<?> newLine;
	private final Field marks;
	private final int used;
	private final Class<?> type;

	private EditorImports(Class<?> scope) throws ReflectiveOperationException {
		ClassLoader compiler = scope.getClassLoader();
		Class<?> binding = compiler.loadClass(LOOKUP + "Binding");
		Class<?> line = compiler.loadClass("org.eclipse.jdt.internal.compiler.ast.ImportReference");
		type = compiler.loadClass(LOOKUP + "ImportBinding");
		imports = open(scope.getDeclaredField("imports"));
		cache = open(scope.getDeclaredField("typeOrPackageCache"));
		itsPackage = open(scope.getDeclaredField("fPackage"));
		file = open(scope.getDeclaredField("referenceContext"));
		packageLine = open(file.getType().getDeclaredField("currentPackage"));
		name = open(type.getDeclaredField("compoundName"));
		isWholePackage = open(type.getDeclaredField("onDemand"));
		find = open(scope.getDeclaredMethod("getImport", char[][].class, boolean.class, int.class));
		exists = open(binding.getDeclaredMethod("isValidBinding"));
		module = open(scope.getDeclaredMethod("module"));
		findInPackage = open(compiler.loadClass(LOOKUP + "PackageBinding").getDeclaredMethod("getTypeOrPackage", char[].class, module.getReturnType(), boolean.class));
		cached = open(cache.getType().getDeclaredMethod("get", char[].class));
		keep = open(cache.getType().getDeclaredMethod("put", char[].class, Object.class));
		newImport = open(type.getDeclaredConstructor(char[][].class, boolean.class, binding, line));
		newLine = open(line.getDeclaredConstructor(char[][].class, long[].class, boolean.class, int.class));
		marks = open(line.getField("bits"));
		used = line.getField("Used").getInt(null);
	}

	private static <T extends AccessibleObject> T open(T member) {
		member.setAccessible(true);
		return member;
	}

	private static char[][] parts(String name) {
		return Arrays.stream(name.split("\\.")).map(String::toCharArray).toArray(char[][]::new);
	}

	/** Java calls this before the program starts. */
	public static void premain(String options, Instrumentation java) {
		java.addTransformer(new Change());
	}

	/** Gives the methods another name, and puts new ones in their place that call them. */
	static final class Change implements ClassFileTransformer {
		private static final ClassDesc LETTERS = ConstantDescs.CD_char.arrayType();
		private static final ClassDesc LOADER = ClassDesc.of("java.lang.ClassLoader");
		private static final ClassDesc METHOD = ClassDesc.of("java.lang.reflect.Method");

		@Override
		public byte[] transform(ClassLoader loader, String name, Class<?> old, ProtectionDomain domain, byte[] code) {
			Map<String, Consumer<CodeBuilder>> changes = name == null ? null : CHANGES.get(name);
			if (changes == null) return null;
			ClassFile format = ClassFile.of();
			ClassModel all = format.parse(code);
			return format.transformClass(all, (changed, part) -> {
				if (!(part instanceof MethodModel method) || !changes.containsKey(method.methodName().stringValue())) {
					changed.with(part);
					return;
				}
				String called = method.methodName().stringValue();
				MethodTypeDesc type = method.methodTypeSymbol();
				int flags = method.flags().flagsMask();
				changed.withMethod(called + ORIGINAL, type, flags, same -> method.forEach(same::with));
				changed.withMethodBody(called, type, flags, body ->
						changes.get(called).accept(body.aload(0).invokevirtual(all.thisClass().asSymbol(), called + ORIGINAL, type)));
			});
		}

		/** The compiler doesn't see this class, so it's the long way: Class.forName(...).getMethod("add", Object.class).invoke(null, this) */
		private static void addImports(CodeBuilder body) {
			body.ldc(EditorImports.class.getName())
					.iconst_1()
					.invokestatic(LOADER, "getSystemClassLoader", MethodTypeDesc.of(LOADER))
					.invokestatic(ConstantDescs.CD_Class, "forName", MethodTypeDesc.of(ConstantDescs.CD_Class, ConstantDescs.CD_String, ConstantDescs.CD_boolean, LOADER))
					.ldc("add")
					.iconst_1().anewarray(ConstantDescs.CD_Class).dup().iconst_0().ldc(ConstantDescs.CD_Object).aastore()
					.invokevirtual(ConstantDescs.CD_Class, "getMethod", MethodTypeDesc.of(METHOD, ConstantDescs.CD_String, ConstantDescs.CD_Class.arrayType()))
					.aconst_null()
					.iconst_1().anewarray(ConstantDescs.CD_Object).dup().iconst_0().aload(0).aastore()
					.invokevirtual(METHOD, "invoke", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_Object.arrayType()))
					.pop()
					.return_();
		}

		/** The class in a file has to be called like the file. */
		private static void leaveOutDash(CodeBuilder body) {
			body.astore(1)
					.aload(1).ifThen(Opcode.IFNULL, unknown -> unknown.aconst_null().areturn())
					.aload(1).invokestatic(ConstantDescs.CD_String, "valueOf", MethodTypeDesc.of(ConstantDescs.CD_String, LETTERS))
					.ldc("^-+").ldc("")
					.invokevirtual(ConstantDescs.CD_String, "replaceFirst", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String))
					.invokevirtual(ConstantDescs.CD_String, "toCharArray", MethodTypeDesc.of(LETTERS))
					.areturn();
		}
	}

	/** @param scope what the compiler knows about a file. When something goes wrong, it only has fewer imports */
	public static void add(Object scope) {
		try {
			FOR_COMPILER.get(scope.getClass()).addTo(scope);
		} catch (ReflectiveOperationException | RuntimeException e) {
			e.printStackTrace();
		}
	}

	private void addTo(Object scope) throws ReflectiveOperationException {
		Object[] list = (Object[]) imports.get(scope);
		if (list == null || packageLine.get(file.get(scope)) != null) return;
		if (Arrays.stream(list).noneMatch(this::isOurs)) {
			list = Stream.concat(Arrays.stream(list), usualOnes(scope)).toArray(size -> (Object[]) Array.newInstance(type, size));
			imports.set(scope, list);
		}
		Object names = cache.get(scope);
		if (names == null) return;
		// From here on, it only looks for single classes in this one.
		for (Object each : list) {
			char[] simple = ((char[][]) name.get(each))[((char[][]) name.get(each)).length - 1];
			if (isOurs(each) && !isWholePackage.getBoolean(each) && cached.invoke(names, simple) == null) keep.invoke(names, simple, each);
		}
	}

	private boolean isOurs(Object each) {
		try {
			return OURS.contains(name.get(each));
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	/** A server that's older than some of them doesn't have all. */
	private Stream<Object> usualOnes(Object scope) throws ReflectiveOperationException {
		Stream.Builder<Object> all = Stream.builder();
		for (char[][] each : PACKAGES) {
			Object found = find.invoke(scope, each, true, 0);
			if (found != null && (boolean) exists.invoke(found)) all.add(newImport.newInstance(each, true, found, null));
		}
		Object inherited = find.invoke(scope, INHERITED, false, 0);
		if (inherited != null && (boolean) exists.invoke(inherited)) {
			Object line = newLine.newInstance(INHERITED, new long[INHERITED.length], true, Modifier.STATIC);
			// It warns about lines that nobody needs.
			marks.setInt(line, marks.getInt(line) | used);
			all.add(newImport.newInstance(INHERITED, true, inherited, line));
		}
		for (char[][] each : CLASSES) {
			// A class of the script with this name, or one that scripts share, wins.
			if (findInPackage.invoke(itsPackage.get(scope), each[each.length - 1], module.invoke(scope), false) != null) continue;
			Object found = find.invoke(scope, each, false, 0);
			if (found != null && (boolean) exists.invoke(found)) all.add(newImport.newInstance(each, false, found, null));
		}
		return all.build();
	}
}
