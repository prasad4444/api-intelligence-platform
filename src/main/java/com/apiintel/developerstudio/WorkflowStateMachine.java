package com.apiintel.developerstudio;

import com.apiintel.developerstudio.Models.Step;
import com.apiintel.developerstudio.Models.StepKey;
import com.apiintel.developerstudio.Models.StepState;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Pure workflow rules for the twelve-step Developer Studio pipeline.
 * No persistence, no I/O: every method is a function of its inputs.
 */
public final class WorkflowStateMachine {

    /** Steps in execution order. */
    public static final List<StepKey> ORDER = List.of(StepKey.values());

    /** Steps skipped when a story declares no API/contract change. */
    public static final Set<StepKey> CONTRACT_STEPS =
            EnumSet.of(StepKey.SWAGGER_CHANGE, StepKey.POSTMAN_SYNC);

    private static final Map<StepState, Set<StepState>> ALLOWED = new EnumMap<>(StepState.class);

    static {
        ALLOWED.put(StepState.PENDING, EnumSet.of(
                StepState.RUNNING, StepState.WAITING_FOR_INPUT, StepState.WAITING_FOR_APPROVAL,
                StepState.BLOCKED, StepState.SKIPPED, StepState.CANCELLED));
        ALLOWED.put(StepState.RUNNING, EnumSet.of(
                StepState.WAITING_FOR_INPUT, StepState.WAITING_FOR_APPROVAL, StepState.COMPLETED,
                StepState.FAILED, StepState.BLOCKED, StepState.CANCELLED));
        ALLOWED.put(StepState.WAITING_FOR_INPUT, EnumSet.of(
                StepState.RUNNING, StepState.FAILED, StepState.BLOCKED, StepState.CANCELLED));
        ALLOWED.put(StepState.WAITING_FOR_APPROVAL, EnumSet.of(
                StepState.RUNNING, StepState.FAILED, StepState.BLOCKED, StepState.CANCELLED));
        // Failed / blocked steps may be retried, reset, skipped, or abandoned.
        ALLOWED.put(StepState.FAILED, EnumSet.of(
                StepState.PENDING, StepState.RUNNING, StepState.SKIPPED, StepState.CANCELLED));
        ALLOWED.put(StepState.BLOCKED, EnumSet.of(
                StepState.PENDING, StepState.RUNNING, StepState.SKIPPED, StepState.CANCELLED));
        // Terminal states have no outgoing transitions.
        ALLOWED.put(StepState.COMPLETED, EnumSet.noneOf(StepState.class));
        ALLOWED.put(StepState.SKIPPED, EnumSet.noneOf(StepState.class));
        ALLOWED.put(StepState.CANCELLED, EnumSet.noneOf(StepState.class));
    }

    private WorkflowStateMachine() {
    }

    public static boolean isTerminal(StepState state) {
        return state == StepState.COMPLETED || state == StepState.SKIPPED || state == StepState.CANCELLED;
    }

    public static boolean canTransition(StepState from, StepState to) {
        if (from == null || to == null || from == to) {
            return false;
        }
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    /** Throws {@link IllegalStateException} when the transition is not allowed. */
    public static void requireTransition(StepKey step, StepState from, StepState to) {
        if (!canTransition(from, to)) {
            throw new IllegalStateException(
                    "Step " + step + " cannot move from " + from + " to " + to);
        }
    }

    /**
     * Initial state of every step for a new run. When {@code noApiChange} is
     * true the contract steps start {@link StepState#SKIPPED}; everything else
     * starts {@link StepState#PENDING}.
     */
    public static Map<StepKey, StepState> initialStates(boolean noApiChange) {
        Map<StepKey, StepState> states = new EnumMap<>(StepKey.class);
        for (StepKey step : ORDER) {
            states.put(step, noApiChange && CONTRACT_STEPS.contains(step)
                    ? StepState.SKIPPED : StepState.PENDING);
        }
        return states;
    }

    /** First step (in pipeline order) still waiting to run, if any. */
    public static Optional<StepKey> nextPending(Map<StepKey, StepState> states) {
        for (StepKey step : ORDER) {
            if (states.get(step) == StepState.PENDING) {
                return Optional.of(step);
            }
        }
        return Optional.empty();
    }

    public static Optional<StepKey> nextPending(List<Step> steps) {
        return nextPending(toStateMap(steps));
    }

    /**
     * Where a run should resume: the earliest step that failed, is blocked, or
     * is waiting on a person; otherwise the next pending step. Empty when the
     * run is finished (every step terminal) or a step is actively running.
     */
    public static Optional<StepKey> resumePoint(Map<StepKey, StepState> states) {
        for (StepKey step : ORDER) {
            StepState state = states.get(step);
            if (state == StepState.FAILED || state == StepState.BLOCKED
                    || state == StepState.WAITING_FOR_INPUT
                    || state == StepState.WAITING_FOR_APPROVAL) {
                return Optional.of(step);
            }
            if (state == StepState.RUNNING) {
                return Optional.empty();
            }
        }
        return nextPending(states);
    }

    public static Optional<StepKey> resumePoint(List<Step> steps) {
        return resumePoint(toStateMap(steps));
    }

    /** Percentage (0–100) of steps that are completed or skipped. */
    public static int progressPercent(Map<StepKey, StepState> states) {
        if (states.isEmpty()) {
            return 0;
        }
        long done = ORDER.stream()
                .map(states::get)
                .filter(s -> s == StepState.COMPLETED || s == StepState.SKIPPED)
                .count();
        return (int) Math.round(done * 100.0 / ORDER.size());
    }

    public static int progressPercent(List<Step> steps) {
        return progressPercent(toStateMap(steps));
    }

    public static Map<StepKey, StepState> toStateMap(List<Step> steps) {
        Map<StepKey, StepState> states = new EnumMap<>(StepKey.class);
        if (steps != null) {
            for (Step step : steps) {
                if (step != null && step.stepKey() != null) {
                    states.put(step.stepKey(), step.state());
                }
            }
        }
        return states;
    }
}
