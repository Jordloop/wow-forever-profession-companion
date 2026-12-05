package com.wowcompanion.market.api;

import java.util.List;
import java.util.Map;

import com.wowcompanion.market.application.MarketService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class MarketController {
    private final MarketService service;

    public MarketController(MarketService service) {
        this.service = service;
    }

    @GetMapping("/markets/coverage")
    public Map<String, Object> coverage() {
        return service.currentCoverage();
    }

    @GetMapping("/markets/{itemId}")
    public Map<String, Object> snapshot(@PathVariable long itemId) {
        return service.snapshot(itemId);
    }

    @GetMapping("/markets/{itemId}/history")
    public List<Map<String, Object>> history(@PathVariable long itemId) {
        return service.history(itemId);
    }

    @GetMapping("/markets/{itemId}/listings")
    public List<Map<String, Object>> listings(
            @PathVariable long itemId,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return service.listings(itemId, limit, offset);
    }

    @GetMapping("/markets/watchlist")
    public List<Map<String, Object>> watchlist() {
        return service.watchlist();
    }

    @PutMapping("/markets/watchlist/{itemId}")
    public Map<String, Object> addWatchlist(@PathVariable long itemId) {
        return service.addWatchlist(itemId);
    }

    @DeleteMapping("/markets/watchlist/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeWatchlist(@PathVariable long itemId) {
        service.removeWatchlist(itemId);
    }
}
