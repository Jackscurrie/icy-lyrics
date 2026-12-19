export type CancelableTask = {
    Cancel: () => void;
    Reset: () => void;
};

function Until<T>(
    statement: T | (() => T),
    callback: () => void,
    maxRepeats: number = Infinity
): CancelableTask {
    let isCancelled = false;
    let timeout: ReturnType<typeof setTimeout>;
    let executedCount = 0;

    const resolveStatement = (): T => (typeof statement === 'function' ? (statement as () => T)() : statement);

    const runner = () => {
        if (isCancelled || executedCount >= maxRepeats) return;

        const conditionMet = resolveStatement();
        if (!conditionMet) {
            callback();
            executedCount++;
            timeout = setTimeout(runner, 16);
        }
    };

    timeout = setTimeout(runner, 0);

    return {
        Cancel() {
            clearTimeout(timeout);
            isCancelled = true;
        },
        Reset() {
            if (executedCount >= maxRepeats || isCancelled) {
                isCancelled = false;
                executedCount = 0;
                runner();
            }
        },
    };
}

function When<T>(
    statement: T | (() => T),
    callback: (statement: T) => void,
    repeater: number = 1
): CancelableTask {
    let isCancelled = false;
    let timeout: ReturnType<typeof setTimeout>;
    let executionsRemaining = repeater;

    const resolveStatement = (): T => (typeof statement === 'function' ? (statement as () => T)() : statement);

    let delay = 16;
    const runner = () => {
        if (isCancelled || executionsRemaining <= 0) return;
        let value: T | undefined;
        try {
            value = resolveStatement();
        } catch {
            // Spotify may still be injecting the API that the predicate reads.
        }
        if (!value) {
            timeout = setTimeout(runner, delay);
            delay = Math.min(delay * 2, 1000);
            return;
        }
        delay = 16;
        executionsRemaining--;
        callback(value);
        if (!isCancelled && executionsRemaining > 0) timeout = setTimeout(runner, delay);
    };

    timeout = setTimeout(runner, 0);

    return {
        Cancel() {
            clearTimeout(timeout);
            isCancelled = true;
        },
        Reset() {
            if (executionsRemaining <= 0 || isCancelled) {
                isCancelled = false;
                delay = 16;
                executionsRemaining = repeater;
                runner();
            }
        },
    };
}

const Whentil = {
    When,
    Until,
}

export default Whentil;
