package master.com.mCreator.npc;

/**
 * A Mojang skin texture. {@code signature} may be null for unsigned skins,
 * which still render fine on servers in offline mode.
 */
public record Skin(String owner, String value, String signature, long fetchedAt) {

    /** The blank fallback used when a lookup fails and no cache entry exists. */
    public static final Skin NONE = new Skin("", "", null, 0L);

    public boolean isEmpty() {
        return value == null || value.isEmpty();
    }
}
