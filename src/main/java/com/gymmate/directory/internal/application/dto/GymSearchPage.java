package com.gymmate.directory.internal.application.dto;

import java.util.List;

/** One page of search results. There is deliberately no total: it would size the directory for scrapers. */
public record GymSearchPage(List<GymCard> gyms, boolean hasMore) {
}
