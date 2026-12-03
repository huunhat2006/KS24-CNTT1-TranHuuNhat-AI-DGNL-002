package vn.rikkei.libra.ai;

import java.util.List;

public record AiRecommendationResponse(String query, List<AiRecommendationItem> items, String model) {
}
