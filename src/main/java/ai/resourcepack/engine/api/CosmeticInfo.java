package ai.resourcepack.engine.api;

/**
 * What a cosmetic is.
 *
 * @param id   {@code namespace:path}
 * @param name what players are told it is called
 * @param slot the slot it is worn in; one cosmetic per slot per player
 */
public record CosmeticInfo(ContentId id, String name, String slot) {
}
