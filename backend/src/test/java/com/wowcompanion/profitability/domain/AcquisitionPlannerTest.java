package com.wowcompanion.profitability.domain;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static com.wowcompanion.profitability.domain.AcquisitionPlanner.*;
import static org.junit.jupiter.api.Assertions.*;

class AcquisitionPlannerTest {
    private static Requirement need(long id, long quantity) {
        return new Requirement(id, BigInteger.valueOf(quantity));
    }

    private static Recipe recipe(String name, long output, int yield, Eligibility eligibility,
                                 Ingredient... ingredients) {
        return new Recipe(name, name, output, yield, List.of(ingredients), eligibility, List.of());
    }

    private static AcquisitionPlanner planner(Map<Long, Item> items, Recipe... recipes) {
        return new AcquisitionPlanner(items::get, id -> java.util.Arrays.stream(recipes)
                .filter(recipe -> recipe.outputItemId() == id).toList());
    }

    @Test
    void comparesPurchasesWithCraftingAndSeparatesCashFromOpportunityCost() {
        var expensive = recipe("expensive", 1, 1, Eligibility.VERIFIED, new Ingredient(2, 1));
        var cheap = recipe("cheap", 1, 1, Eligibility.VERIFIED, new Ingredient(3, 1));
        Map<Long, Item> items = Map.of(1L, new Item("bar", 1, 12L),
                2L, new Item("expensive ore", 0, 20L), 3L, new Item("cheap ore", 1, 5L));
        var plan = planner(items, expensive, cheap).plan(List.of(need(1, 2)), 9).verified();
        assertEquals("10", plan.economicMaterialCost().value());
        assertEquals("5", plan.cashRequired().value());
        assertEquals("5", plan.ownedOpportunityCost().value());
        assertTrue(plan.steps().stream().anyMatch(step -> "cheap".equals(step.recipeId())));
        assertFalse(plan.steps().stream().anyMatch(step -> "expensive".equals(step.recipeId())));

        var direct = planner(Map.of(1L, new Item("bar", 0, 2L),
                        2L, new Item("ore", 0, 5L)), expensive)
                .plan(List.of(need(1, 1)), 9).verified();
        assertEquals("2", direct.economicMaterialCost().value());
        assertEquals("BUY", direct.steps().getFirst().action());
    }

    @Test
    void sharesInventoryAcrossBranchesAndRetainsYieldSurplus() {
        var a = recipe("a", 1, 2, Eligibility.VERIFIED, new Ingredient(3, 1));
        var b = recipe("b", 2, 1, Eligibility.VERIFIED, new Ingredient(3, 1));
        var plan = planner(Map.of(1L, new Item("a", 0, 100L), 2L, new Item("b", 0, 100L),
                        3L, new Item("shared", 1, 10L)), a, b)
                .plan(List.of(need(1, 1), need(2, 1)), 9).verified();
        assertEquals("20", plan.economicMaterialCost().value());
        assertEquals("10", plan.cashRequired().value());
        assertEquals("10", plan.ownedOpportunityCost().value());
        assertEquals("1", plan.surplus().getFirst().quantity());
        assertEquals(1, plan.steps().stream().filter(step -> step.action().equals("USE_OWNED")).count());
    }

    @Test
    void supportsMultipleLevelsAndKeepsUnknownEligibilityConditional() {
        var first = recipe("first", 1, 1, Eligibility.CONDITIONAL, new Ingredient(2, 1));
        var second = recipe("second", 2, 1, Eligibility.VERIFIED, new Ingredient(3, 1));
        var result = planner(Map.of(1L, new Item("a", 0, 50L), 2L, new Item("b", 0, 30L),
                        3L, new Item("raw", 0, 5L)), first, second)
                .plan(List.of(need(1, 1)), 9);
        assertEquals("50", result.verified().economicMaterialCost().value());
        assertEquals("5", result.conditional().economicMaterialCost().value());
        assertEquals("CONDITIONAL", result.conditional().status());
        assertTrue(result.conditional().limitations().contains("RECIPE_ELIGIBILITY_UNKNOWN"));
    }

    @Test
    void mixesDifferentRecipeYieldsWhenThatReducesEconomicCost() {
        var two = recipe("two", 1, 2, Eligibility.VERIFIED, new Ingredient(2, 1));
        var three = recipe("three", 1, 3, Eligibility.VERIFIED, new Ingredient(3, 1));
        var plan = planner(Map.of(1L, new Item("product", 0, 100L),
                        2L, new Item("x", 0, 3L), 3L, new Item("y", 0, 4L)), two, three)
                .plan(List.of(need(1, 5)), 9).verified();
        assertEquals("7", plan.economicMaterialCost().value());
        assertTrue(plan.steps().stream().anyMatch(step -> "two".equals(step.recipeId())));
        assertTrue(plan.steps().stream().anyMatch(step -> "three".equals(step.recipeId())));
        assertTrue(plan.surplus().isEmpty());
    }

    @Test
    void reportsUnknownsCyclesAndBoundedSearchWithoutInventingZero() {
        var cyclic = recipe("cycle", 1, 1, Eligibility.VERIFIED, new Ingredient(1, 1));
        var unknown = planner(Map.of(1L, new Item("item", null, null)), cyclic)
                .plan(List.of(need(1, 1)), 9);
        assertNull(unknown.verified().economicMaterialCost().value());
        assertNull(unknown.verified().cashRequired().value());
        assertEquals("0", unknown.verified().ownedOpportunityCost().value());
        assertTrue(unknown.verified().limitations().contains("INVENTORY_QUANTITY_UNKNOWN"));
        assertTrue(unknown.limitations().contains("RECIPE_DEPENDENCY_CYCLE"));

        var bounded = planner(Map.of(1L, new Item("item", 100, 1L)))
                .plan(List.of(need(1, 100)), 9);
        assertTrue(bounded.limitations().contains("PLANNING_BRANCH_LIMIT"));
    }

    @Test
    void retainsKnownZeroCashForOwnedItemsWithUnknownMarketValue() {
        var plan = planner(Map.of(1L, new Item("item", 1, null)))
                .plan(List.of(need(1, 1)), 9).verified();
        assertEquals("UNAVAILABLE", plan.status());
        assertEquals("0", plan.cashRequired().value());
        assertNull(plan.economicMaterialCost().value());
        assertNull(plan.ownedOpportunityCost().value());
    }

    @Test
    void largeQuantitiesRemainExactAndBounded() {
        var demand = new BigInteger("100000000000000000000000");
        var planner = planner(Map.of(1L, new Item("item", 0, 7L)));
        var result = planner.plan(List.of(new Requirement(1, demand)), 9);
        assertEquals(demand.multiply(BigInteger.valueOf(7)).toString(),
                result.verified().economicMaterialCost().value());
        assertEquals(result, planner.plan(List.of(new Requirement(1, demand)), 9));
        assertEquals(List.of("MATERIAL_REFERENCE_INCOMPLETE"),
                planner.plan(List.of(new Requirement(1, BigInteger.ZERO)), 9).limitations());
    }
}
