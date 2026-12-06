package com.wowcompanion.profitability.domain;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Bounded enumeration of acquisition choices. Inventory and produced surplus belong to
 * the whole candidate, rather than to an individual material branch.
 */
public final class AcquisitionPlanner {
    public enum Eligibility { VERIFIED, CONDITIONAL, INELIGIBLE }
    public record Ingredient(long itemId, int quantity) {}
    public record Recipe(String id, String name, long outputItemId, int outputQuantity,
                         List<Ingredient> ingredients, Eligibility eligibility,
                         List<String> limitations) {}
    public record Item(String name, Integer owned, Long price) {}
    public record Requirement(long itemId, BigInteger quantity) {}
    public record Step(String action, long itemId, String name, String quantity,
                       String recipeId, String recipeName, String batches,
                       String produced, String surplus, Eligibility eligibility) {}
    public record Surplus(long itemId, String name, String quantity) {}
    public record Amount(String value, List<String> reasons) {}
    public record Plan(String status, List<Step> steps, List<Surplus> surplus,
                       Amount cashRequired, Amount ownedOpportunityCost,
                       Amount economicMaterialCost, List<String> limitations) {}
    public record Result(Plan verified, Plan conditional, List<String> limitations) {}

    private static final int MAX_STATES = 20000;
    private static final int MAX_BRANCH_QUANTITY = 12;
    private static final int MAX_DEPTH = 8;
    private static final int MAX_PENDING = 80;
    private static final BigInteger ZERO = BigInteger.ZERO;
    private final Function<Long, Item> items;
    private final Function<Long, List<Recipe>> recipes;
    private int visited;
    private Plan bestVerified;
    private Plan bestConditional;
    private final Set<String> limitations = new LinkedHashSet<>();

    public AcquisitionPlanner(Function<Long, Item> items, Function<Long, List<Recipe>> recipes) {
        this.items = items;
        this.recipes = recipes;
    }

    public Result plan(List<Requirement> requirements, long parentOutputId) {
        visited = 0;
        bestVerified = null;
        bestConditional = null;
        limitations.clear();
        if (requirements.isEmpty()) {
            return new Result(null, null, List.of("MATERIAL_REFERENCE_INCOMPLETE"));
        }
        List<Task> tasks = new ArrayList<>();
        for (Requirement requirement : requirements) {
            if (requirement.itemId() <= 0 || requirement.quantity() == null
                    || requirement.quantity().signum() <= 0) {
                return new Result(null, null, List.of("MATERIAL_REFERENCE_INCOMPLETE"));
            }
            tasks.add(new Need(requirement.itemId(), requirement.quantity(),
                    parentOutputId > 0 ? Set.of(parentOutputId) : Set.of(), 0, false));
        }
        search(tasks, new State());
        return new Result(bestVerified, bestConditional, List.copyOf(limitations));
    }

    private sealed interface Task permits Need, CompleteCraft {}
    private record Need(long itemId, BigInteger quantity, Set<Long> ancestors,
                        int recipeIndex, boolean inventoryConsidered) implements Task {}
    private record CompleteCraft(Step step, BigInteger surplus) implements Task {}

    private static final class State {
        final Map<Long, BigInteger> inventory = new HashMap<>();
        final Map<Long, BigInteger> surplus = new HashMap<>();
        final List<Step> steps = new ArrayList<>();
        final Set<String> limitations = new LinkedHashSet<>();
        BigInteger cash = ZERO;
        BigInteger opportunity = ZERO;
        BigInteger economic = ZERO;
        boolean conditional;
        boolean cashUnknown;
        boolean opportunityUnknown;
        boolean economicUnknown;

        State copy() {
            State next = new State();
            next.inventory.putAll(inventory);
            next.surplus.putAll(surplus);
            next.steps.addAll(steps);
            next.limitations.addAll(limitations);
            next.cash = cash;
            next.opportunity = opportunity;
            next.economic = economic;
            next.conditional = conditional;
            next.cashUnknown = cashUnknown;
            next.opportunityUnknown = opportunityUnknown;
            next.economicUnknown = economicUnknown;
            return next;
        }
    }

    private void search(List<Task> tasks, State state) {
        if (++visited > MAX_STATES) {
            limitations.add("PLANNING_LIMIT_REACHED");
            return;
        }
        if (tasks.isEmpty()) {
            consider(state);
            return;
        }
        if (tasks.size() > MAX_PENDING) {
            limitations.add("PLANNING_LIMIT_REACHED");
            return;
        }
        Task first = tasks.getFirst();
        List<Task> rest = tasks.subList(1, tasks.size());
        if (first instanceof CompleteCraft craft) {
            State next = state.copy();
            next.steps.add(craft.step());
            if (craft.surplus().signum() > 0) {
                next.surplus.merge(craft.step().itemId(), craft.surplus(), BigInteger::add);
            }
            search(List.copyOf(rest), next);
            return;
        }
        Need need = (Need) first;
        Item item = items.apply(need.itemId());
        if (item == null) throw new IllegalStateException("Missing acquisition item context.");
        BigInteger available = state.surplus.getOrDefault(need.itemId(), ZERO);
        BigInteger reused = available.min(need.quantity());
        if (reused.signum() > 0) {
            State next = state.copy();
            next.surplus.put(need.itemId(), available.subtract(reused));
            next.steps.add(new Step("USE_SURPLUS", need.itemId(), item.name(), reused.toString(),
                    null, null, null, null, null, null));
            continueNeed(need, need.quantity().subtract(reused), rest, next);
            return;
        }
        if (!need.inventoryConsidered()) {
            if (item.owned() == null) {
                State next = state.copy();
                next.limitations.add("INVENTORY_QUANTITY_UNKNOWN");
                search(prepend(new Need(need.itemId(), need.quantity(), need.ancestors(),
                        need.recipeIndex(), true), rest), next);
                return;
            }
            if (item.owned() < 0) throw new IllegalArgumentException("Invalid inventory quantity.");
            BigInteger owned = state.inventory.getOrDefault(need.itemId(), BigInteger.valueOf(item.owned()));
            for (BigInteger use : choices(owned.min(need.quantity()), true)) {
                State next = state.copy();
                next.inventory.put(need.itemId(), owned.subtract(use));
                if (use.signum() > 0) {
                    next.steps.add(new Step("USE_OWNED", need.itemId(), item.name(), use.toString(),
                            null, null, null, null, null, null));
                    addOwnedCost(next, use, item.price());
                }
                search(prepend(new Need(need.itemId(), need.quantity().subtract(use),
                        need.ancestors(), need.recipeIndex(), true), rest), next);
            }
            return;
        }
        if (need.quantity().signum() == 0) {
            search(List.copyOf(rest), state);
            return;
        }

        State buy = state.copy();
        buy.steps.add(new Step("BUY", need.itemId(), item.name(), need.quantity().toString(),
                null, null, null, null, null, null));
        addPurchaseCost(buy, need.quantity(), item.price());
        search(List.copyOf(rest), buy);

        List<Recipe> options = recipes.apply(need.itemId()).stream()
                .sorted(Comparator.comparing(Recipe::id)).toList();
        if (options.size() > MAX_BRANCH_QUANTITY) {
            limitations.add("PLANNING_BRANCH_LIMIT");
            options = options.subList(0, MAX_BRANCH_QUANTITY);
        }
        if (need.ancestors().contains(need.itemId())) {
            if (!options.isEmpty()) limitations.add("RECIPE_DEPENDENCY_CYCLE");
            return;
        }
        if (need.ancestors().size() >= MAX_DEPTH) {
            if (!options.isEmpty()) limitations.add("PLANNING_DEPTH_LIMIT");
            return;
        }
        for (int index = need.recipeIndex(); index < options.size(); index++) {
            Recipe recipe = options.get(index);
            if (recipe.eligibility() == Eligibility.INELIGIBLE) continue;
            if (recipe.outputItemId() != need.itemId() || recipe.outputQuantity() <= 0
                    || recipe.ingredients().isEmpty()
                    || recipe.ingredients().stream().anyMatch(i -> i.itemId() <= 0 || i.quantity() <= 0)) {
                limitations.add("INTERMEDIATE_REFERENCE_INCOMPLETE");
                continue;
            }
            BigInteger yield = BigInteger.valueOf(recipe.outputQuantity());
            BigInteger max = need.quantity().add(yield).subtract(BigInteger.ONE).divide(yield);
            for (BigInteger batches : choices(max, false)) {
                BigInteger produced = batches.multiply(yield);
                BigInteger used = produced.min(need.quantity());
                BigInteger extra = produced.subtract(used);
                State next = state.copy();
                if (recipe.eligibility() == Eligibility.CONDITIONAL) {
                    next.conditional = true;
                    next.limitations.add("RECIPE_ELIGIBILITY_UNKNOWN");
                }
                next.limitations.addAll(recipe.limitations());
                Step craft = new Step("CRAFT", need.itemId(), item.name(), used.toString(),
                        recipe.id(), recipe.name(), batches.toString(), produced.toString(),
                        extra.toString(), recipe.eligibility());
                Set<Long> ancestors = new LinkedHashSet<>(need.ancestors());
                ancestors.add(need.itemId());
                List<Task> pending = new ArrayList<>();
                for (Ingredient ingredient : recipe.ingredients()) {
                    pending.add(new Need(ingredient.itemId(),
                            batches.multiply(BigInteger.valueOf(ingredient.quantity())),
                            Set.copyOf(ancestors), 0, false));
                }
                pending.add(new CompleteCraft(craft, extra));
                BigInteger remaining = need.quantity().subtract(used);
                if (remaining.signum() > 0) {
                    pending.add(new Need(need.itemId(), remaining, need.ancestors(), index + 1, true));
                }
                pending.addAll(rest);
                search(pending, next);
            }
        }
    }

    private void continueNeed(Need need, BigInteger remaining, List<Task> rest, State state) {
        if (remaining.signum() == 0) search(List.copyOf(rest), state);
        else search(prepend(new Need(need.itemId(), remaining, need.ancestors(),
                need.recipeIndex(), need.inventoryConsidered()), rest), state);
    }

    private List<BigInteger> choices(BigInteger max, boolean includeZero) {
        List<BigInteger> result = new ArrayList<>();
        if (includeZero) result.add(ZERO);
        if (max.compareTo(BigInteger.valueOf(MAX_BRANCH_QUANTITY)) > 0) {
            limitations.add("PLANNING_BRANCH_LIMIT");
            result.add(BigInteger.ONE);
            result.add(max);
        } else {
            for (int value = 1; value <= max.intValue(); value++) {
                result.add(BigInteger.valueOf(value));
            }
        }
        return result;
    }

    private static List<Task> prepend(Task task, List<Task> rest) {
        List<Task> result = new ArrayList<>(rest.size() + 1);
        result.add(task);
        result.addAll(rest);
        return result;
    }

    private static void addOwnedCost(State state, BigInteger quantity, Long price) {
        if (price == null) {
            state.opportunityUnknown = true;
            state.economicUnknown = true;
        } else {
            if (price < 0) throw new IllegalArgumentException("Invalid market price.");
            BigInteger value = quantity.multiply(BigInteger.valueOf(price));
            state.opportunity = state.opportunity.add(value);
            state.economic = state.economic.add(value);
        }
    }

    private static void addPurchaseCost(State state, BigInteger quantity, Long price) {
        if (price == null) {
            state.cashUnknown = true;
            state.economicUnknown = true;
        } else {
            if (price < 0) throw new IllegalArgumentException("Invalid market price.");
            BigInteger value = quantity.multiply(BigInteger.valueOf(price));
            state.cash = state.cash.add(value);
            state.economic = state.economic.add(value);
        }
    }

    private void consider(State state) {
        List<Surplus> surplus = state.surplus.entrySet().stream()
                .filter(entry -> entry.getValue().signum() > 0)
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> new Surplus(entry.getKey(), items.apply(entry.getKey()).name(),
                        entry.getValue().toString()))
                .toList();
        String status = state.conditional ? "CONDITIONAL"
                : state.cashUnknown || state.economicUnknown ? "UNAVAILABLE" : "VERIFIED";
        Plan candidate = new Plan(status,
                List.copyOf(state.steps), surplus,
                amount(state.cash, state.cashUnknown),
                amount(state.opportunity, state.opportunityUnknown),
                amount(state.economic, state.economicUnknown), List.copyOf(state.limitations));
        if (state.conditional) {
            if (better(candidate, bestConditional)) bestConditional = candidate;
        } else if (better(candidate, bestVerified)) {
            bestVerified = candidate;
        }
    }

    private static Amount amount(BigInteger value, boolean unknown) {
        return unknown ? new Amount(null, List.of("MARKET_PRICE_UNKNOWN"))
                : new Amount(value.toString(), List.of());
    }

    private static boolean better(Plan candidate, Plan current) {
        if (current == null) return true;
        String a = candidate.economicMaterialCost().value();
        String b = current.economicMaterialCost().value();
        if (a == null && b != null) return false;
        if (a != null && b == null) return true;
        if (a != null) {
            int cost = new BigInteger(a).compareTo(new BigInteger(b));
            if (cost != 0) return cost < 0;
        }
        String cashA = candidate.cashRequired().value();
        String cashB = current.cashRequired().value();
        return cashA != null && (cashB == null
                || new BigInteger(cashA).compareTo(new BigInteger(cashB)) < 0);
    }
}
