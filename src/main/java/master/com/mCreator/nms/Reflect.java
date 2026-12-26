package master.com.mCreator.nms;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Small reflection toolkit used by {@link PacketBridge}.
 *
 * <p>Everything here is deliberately forgiving: lookups are done by shape
 * (parameter types, field types) rather than by exact signature, so a Minecraft
 * update that reorders a record component or adds a field does not immediately
 * break the plugin.</p>
 *
 * <p>Some Minecraft packets have no usable public constructor - they are only
 * built server-side from a live entity. For those we allocate the object
 * without running a constructor and write the fields directly, which is what
 * {@code allocate} and {@code writeField} are for.</p>
 */
public final class Reflect {

    private static final Object UNSAFE;
    private static final Method M_ALLOCATE;
    private static final Method M_OBJECT_FIELD_OFFSET;
    private static final Method M_PUT_OBJECT;
    private static final Method M_PUT_INT;
    private static final Method M_PUT_BYTE;
    private static final Method M_PUT_BOOLEAN;
    private static final Method M_PUT_FLOAT;
    private static final Method M_PUT_DOUBLE;

    static {
        Object unsafe = null;
        Method allocate = null, offset = null, putObj = null, putInt = null,
                putByte = null, putBool = null, putFloat = null, putDouble = null;
        try {
            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            unsafe = theUnsafe.get(null);

            allocate = unsafeClass.getMethod("allocateInstance", Class.class);
            offset = unsafeClass.getMethod("objectFieldOffset", Field.class);
            putObj = unsafeClass.getMethod("putObject", Object.class, long.class, Object.class);
            putInt = unsafeClass.getMethod("putInt", Object.class, long.class, int.class);
            putByte = unsafeClass.getMethod("putByte", Object.class, long.class, byte.class);
            putBool = unsafeClass.getMethod("putBoolean", Object.class, long.class, boolean.class);
            putFloat = unsafeClass.getMethod("putFloat", Object.class, long.class, float.class);
            putDouble = unsafeClass.getMethod("putDouble", Object.class, long.class, double.class);
        } catch (Throwable ignored) {
            // Left null; callers surface a clear error instead.
        }
        UNSAFE = unsafe;
        M_ALLOCATE = allocate;
        M_OBJECT_FIELD_OFFSET = offset;
        M_PUT_OBJECT = putObj;
        M_PUT_INT = putInt;
        M_PUT_BYTE = putByte;
        M_PUT_BOOLEAN = putBool;
        M_PUT_FLOAT = putFloat;
        M_PUT_DOUBLE = putDouble;
    }

    private Reflect() {
    }

    public static boolean unsafeAvailable() {
        return UNSAFE != null;
    }

    // ---------------------------------------------------------------- classes

    /** Returns the first of {@code names} that resolves, or throws. */
    public static Class<?> clazz(String... names) {
        for (String name : names) {
            try {
                return Class.forName(name);
            } catch (ClassNotFoundException ignored) {
                // try the next candidate
            }
        }
        throw new IllegalStateException("None of these classes exist: " + String.join(", ", names));
    }

    /** Returns the first of {@code names} that resolves, or {@code null}. */
    public static Class<?> classOrNull(String... names) {
        try {
            return clazz(names);
        } catch (IllegalStateException e) {
            return null;
        }
    }

    /** Resolves a nested class such as {@code Outer$Inner}. */
    public static Class<?> nested(Class<?> outer, String simpleName) {
        for (Class<?> c : outer.getDeclaredClasses()) {
            if (c.getSimpleName().equals(simpleName)) {
                return c;
            }
        }
        throw new IllegalStateException("No nested class " + simpleName + " in " + outer.getName());
    }

    // ------------------------------------------------------------ constructors

    /** Finds a constructor by exact parameter types, searching declared ones too. */
    public static Constructor<?> ctor(Class<?> owner, Class<?>... params) {
        try {
            Constructor<?> c = owner.getDeclaredConstructor(params);
            c.setAccessible(true);
            return c;
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("No constructor " + owner.getName() + shape(params), e);
        }
    }

    /** Finds a constructor by parameter count. Useful when a type moved packages. */
    public static Constructor<?> ctorByCount(Class<?> owner, int count) {
        for (Constructor<?> c : owner.getDeclaredConstructors()) {
            if (c.getParameterCount() == count) {
                c.setAccessible(true);
                return c;
            }
        }
        throw new IllegalStateException("No " + count + "-arg constructor in " + owner.getName());
    }

    /** Returns the constructor with the most parameters - a record's canonical one. */
    public static Constructor<?> widestCtor(Class<?> owner) {
        Constructor<?> best = null;
        for (Constructor<?> c : owner.getDeclaredConstructors()) {
            if (best == null || c.getParameterCount() > best.getParameterCount()) {
                best = c;
            }
        }
        if (best == null) {
            throw new IllegalStateException("No constructor at all in " + owner.getName());
        }
        best.setAccessible(true);
        return best;
    }

    public static Object construct(Constructor<?> c, Object... args) {
        try {
            return c.newInstance(args);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to construct " + c.getDeclaringClass().getName(), t);
        }
    }

    // ----------------------------------------------------------------- methods

    public static Method method(Class<?> owner, String name, Class<?>... params) {
        Class<?> c = owner;
        while (c != null) {
            try {
                Method m = c.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
                c = c.getSuperclass();
            }
        }
        throw new IllegalStateException("No method " + owner.getName() + "#" + name + shape(params));
    }

    /** Finds a method by name and parameter count, ignoring exact types. */
    public static Method methodByCount(Class<?> owner, String name, int count) {
        Class<?> c = owner;
        while (c != null) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == count) {
                    m.setAccessible(true);
                    return m;
                }
            }
            c = c.getSuperclass();
        }
        throw new IllegalStateException("No method " + owner.getName() + "#" + name + "/" + count);
    }

    public static Object invoke(Method m, Object target, Object... args) {
        try {
            return m.invoke(target, args);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to invoke " + m.getName(), t);
        }
    }

    // ------------------------------------------------------------------ fields

    public static Field field(Class<?> owner, String name) {
        Class<?> c = owner;
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            }
        }
        throw new IllegalStateException("No field " + owner.getName() + "#" + name);
    }

    /**
     * Finds an instance field by name, falling back to the only field of the
     * given type when the name has changed.
     */
    public static Field fieldByNameOrType(Class<?> owner, String name, Class<?> type) {
        try {
            return field(owner, name);
        } catch (IllegalStateException e) {
            List<Field> matches = new ArrayList<>();
            Class<?> c = owner;
            while (c != null) {
                for (Field f : c.getDeclaredFields()) {
                    if (type.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        matches.add(f);
                    }
                }
                c = c.getSuperclass();
            }
            if (matches.size() == 1) {
                return matches.get(0);
            }
            throw new IllegalStateException(
                    "No field " + owner.getName() + "#" + name + " and " + matches.size()
                            + " candidates of type " + type.getSimpleName(), e);
        }
    }

    /** Reads a static field by name, or by type when the name has changed. */
    public static Object staticField(Class<?> owner, String name, Class<?> type) {
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(null);
        } catch (Throwable ignored) {
            for (Field f : owner.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())
                        && type != null && type.isAssignableFrom(f.getType())) {
                    try {
                        f.setAccessible(true);
                        return f.get(null);
                    } catch (Throwable ignored2) {
                        // keep looking
                    }
                }
            }
        }
        throw new IllegalStateException("No static field " + owner.getName() + "#" + name);
    }

    public static Object get(Field f, Object target) {
        try {
            return f.get(target);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to read " + f.getName(), t);
        }
    }

    public static Object enumValue(Class<?> enumClass, String name) {
        for (Object constant : enumClass.getEnumConstants()) {
            if (((Enum<?>) constant).name().equals(name)) {
                return constant;
            }
        }
        throw new IllegalStateException("No enum constant " + enumClass.getName() + "." + name);
    }

    // ------------------------------------------------------- unsafe allocation

    /** Creates an instance without running any constructor. */
    public static Object allocate(Class<?> type) {
        requireUnsafe();
        try {
            return M_ALLOCATE.invoke(UNSAFE, type);
        } catch (Throwable t) {
            throw new IllegalStateException("Could not allocate " + type.getName(), t);
        }
    }

    /**
     * Writes a field directly, bypassing {@code final}. Used for packets that
     * only expose a server-side constructor.
     */
    public static void writeField(Object target, Field field, Object value) {
        requireUnsafe();
        try {
            long offset = (long) M_OBJECT_FIELD_OFFSET.invoke(UNSAFE, field);
            Class<?> type = field.getType();
            if (type == int.class) {
                M_PUT_INT.invoke(UNSAFE, target, offset, ((Number) value).intValue());
            } else if (type == byte.class) {
                M_PUT_BYTE.invoke(UNSAFE, target, offset, ((Number) value).byteValue());
            } else if (type == boolean.class) {
                M_PUT_BOOLEAN.invoke(UNSAFE, target, offset, (Boolean) value);
            } else if (type == float.class) {
                M_PUT_FLOAT.invoke(UNSAFE, target, offset, ((Number) value).floatValue());
            } else if (type == double.class) {
                M_PUT_DOUBLE.invoke(UNSAFE, target, offset, ((Number) value).doubleValue());
            } else {
                M_PUT_OBJECT.invoke(UNSAFE, target, offset, value);
            }
        } catch (Throwable t) {
            throw new IllegalStateException("Could not write field " + field.getName(), t);
        }
    }

    public static void writeField(Object target, String name, Class<?> type, Object value) {
        writeField(target, fieldByNameOrType(target.getClass(), name, type), value);
    }

    private static void requireUnsafe() {
        if (UNSAFE == null) {
            throw new IllegalStateException(
                    "sun.misc.Unsafe is unavailable; MCreator cannot build player packets on this JVM");
        }
    }

    private static String shape(Class<?>[] params) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < params.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(params[i].getSimpleName());
        }
        return sb.append(')').toString();
    }
}
