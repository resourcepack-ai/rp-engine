package ai.resourcepack.engine.core.serve;

import ai.resourcepack.engine.core.Messages;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * {@code bundles:} in config.yml: the bundles stacked on top of
 * {@code default-bundle}, and who gets each.
 *
 * <p>A rule names worlds, a permission, both (then both have to hold) or
 * neither (then everybody on this server gets it, which is how one server of a
 * network adds its own pack to the shared one). The order they are written in
 * is the order they stack in, bottom first, for every player: two players with
 * the same bundles hold them the same way round, and what a bundle has to
 * carry of the ones under it is known when it is built.
 *
 * <p>Free of {@code Player}, so who gets what is testable.
 */
public final class BundleRules {

    /** No rules: everybody gets the default bundle and nothing else. */
    public static final BundleRules NONE = new BundleRules(List.of());

    /** One bundle and who it is for. An empty list is every world, a null permission is anybody. */
    record Rule(String bundle, List<Pattern> worlds, String permission) {

        boolean matches(String world, Predicate<String> permissions) {
            if (!worlds.isEmpty() && (world == null
                    || worlds.stream().noneMatch(pattern -> pattern.matcher(world).matches()))) {
                return false;
            }
            return permission == null || permissions != null && permissions.test(permission);
        }
    }

    private final List<Rule> rules;

    private BundleRules(List<Rule> rules) {
        this.rules = List.copyOf(rules);
    }

    /**
     * Reads the section.
     *
     * @param defaultBundle {@code default-bundle}, which everybody has already, so a rule for it is refused
     * @param warn          told, in a sentence each, what was ignored
     */
    public static BundleRules read(ConfigurationSection section, String defaultBundle, Consumer<String> warn) {
        if (section == null) {
            return NONE;
        }
        List<Rule> rules = new ArrayList<>();
        for (String bundle : section.getKeys(false)) {
            if (bundle.equals(defaultBundle)) {
                warn.accept(Messages.get("console.hosting.bundle-rule-for-the-default", "bundle", bundle));
                continue;
            }
            ConfigurationSection rule = section.getConfigurationSection(bundle);
            if (rule == null) {
                // Not a section, so what it was meant to say is anybody's guess,
                // and guessing "everybody" would hand out a pack meant for a few.
                warn.accept(Messages.get("console.hosting.bundle-rule-unreadable", "bundle", bundle));
                continue;
            }
            // One world may be written without the list.
            List<String> names = rule.isString("worlds")
                    ? List.of(rule.getString("worlds", "")) : rule.getStringList("worlds");
            List<Pattern> worlds = new ArrayList<>();
            for (String name : names) {
                if (!name.isBlank()) {
                    worlds.add(world(name.trim()));
                }
            }
            if (rule.contains("worlds") && worlds.isEmpty()) {
                warn.accept(Messages.get("console.hosting.bundle-rule-no-worlds", "bundle", bundle));
                continue;
            }
            String permission = rule.getString("permission", "").trim();
            rules.add(new Rule(bundle, List.copyOf(worlds), permission.isEmpty() ? null : permission));
        }
        return rules.isEmpty() ? NONE : new BundleRules(rules);
    }

    /** A world's name, with {@code *} for any run of characters. Case does not matter. */
    private static Pattern world(String written) {
        String regex = Arrays.stream(written.split("\\*", -1)).map(Pattern::quote).collect(Collectors.joining(".*"));
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /**
     * The bundles somebody gets on top of the default one, bottom first.
     *
     * @param world       the world they are in, or null while they are still
     *                    connecting: then only a bundle for every world counts
     * @param permissions whether they have a permission, or null while that
     *                    cannot be asked yet
     */
    public List<String> wanted(String world, Predicate<String> permissions) {
        if (rules.isEmpty()) {
            return List.of();
        }
        List<String> wanted = new ArrayList<>(rules.size());
        for (Rule rule : rules) {
            if (rule.matches(world, permissions)) {
                wanted.add(rule.bundle());
            }
        }
        return List.copyOf(wanted);
    }

    /** Every bundle a rule names, in stack order, bottom first. */
    public List<String> bundles() {
        return rules.stream().map(Rule::bundle).toList();
    }

    /** Every permission a rule asks for. */
    public Set<String> permissions() {
        Set<String> nodes = new LinkedHashSet<>();
        for (Rule rule : rules) {
            if (rule.permission() != null) {
                nodes.add(rule.permission());
            }
        }
        return nodes;
    }

    public boolean isEmpty() {
        return rules.isEmpty();
    }
}
