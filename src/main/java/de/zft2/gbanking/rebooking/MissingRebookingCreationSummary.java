package de.zft2.gbanking.rebooking;

import java.util.ArrayList;
import java.util.List;

import de.zft2.gbanking.BaseMessages;

public record MissingRebookingCreationSummary(List<MissingRebookingCandidate> candidates,
		List<MissingRebookingRouteSummary> routeSummaries, int splitBookingCount, int pendingSplitBookingCount) implements BaseMessages {

	public MissingRebookingCreationSummary(List<MissingRebookingCandidate> candidates,
			List<MissingRebookingRouteSummary> routeSummaries) {
		this(candidates, routeSummaries, 0, 0);
	}

	public MissingRebookingCreationSummary {
		candidates = candidates != null ? List.copyOf(candidates) : List.of();
		routeSummaries = routeSummaries != null ? List.copyOf(routeSummaries) : List.of();
	}

	public static MissingRebookingCreationSummary empty() {
		return new MissingRebookingCreationSummary(List.of(), List.of());
	}

	public boolean isEmpty() {
		return candidates.isEmpty();
	}

	public int candidateCount() {
		return candidates.size();
	}

	public String splitProtectionText() {
		List<String> paragraphs = new ArrayList<>();
		if (splitBookingCount > 0) {
			paragraphs.add(getText("UI_REBOOKING_ALREADY_SPLIT", splitBookingCount));
		}
		if (pendingSplitBookingCount > 0) {
			paragraphs.add(getText("UI_REBOOKING_SPLIT_PENDING", pendingSplitBookingCount));
		}
		return String.join("\n\n", paragraphs);
	}
}
