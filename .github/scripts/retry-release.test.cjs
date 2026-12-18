const assert = require('node:assert/strict');
const { test } = require('node:test');
const monitor = require('./retry-release.cjs');

const labels = { windows: 'windows-latest', linux: 'ubuntu-latest', mac: 'macos-latest' };
const allocationFailure = [{
    annotation_level: 'failure',
    message: 'The job was not acquired by Runner of type hosted even after multiple attempts'
}];

function build(platform, attempt = 1, overrides = {}) {
    const id = (Object.keys(labels).indexOf(platform) + 1) * 100 + attempt;
    return {
        id, name: `Build ${platform}`, run_attempt: attempt, status: 'completed', conclusion: 'cancelled',
        runner_id: 0, runner_name: null, steps: [], labels: [labels[platform]],
        check_run_url: `https://api.github.com/repos/owner/repo/check-runs/${id}`, ...overrides
    };
}

function harness(jobs, options = {}) {
    const source = {
        id: 42, event: 'push', path: '.github/workflows/release.yml', head_branch: 'v1.2.3+patch',
        head_sha: 'abc123', head_repository: { full_name: 'owner/repo' },
        html_url: 'https://github.com/owner/repo/actions/runs/42',
        status: 'completed', conclusion: 'failure', run_attempt: 1
    };
    const state = {
        jobs, run: { ...source, ...options.run }, requests: [], failures: [], logs: [], clock: 0, reads: 0, polls: 0
    };
    const summary = Object.fromEntries(['addHeading', 'addLink', 'addRaw', 'addTable'].map(name =>
        [name, () => summary]));
    summary.write = async () => {};
    const core = { summary, info: message => state.logs.push(message), setFailed: message => state.failures.push(message) };
    const actions = {
        getWorkflowRun: async () => {
            options.onRead?.(state, ++state.reads);
            return { data: { ...state.run } };
        },
        listJobsForWorkflowRun: () => { throw new Error('Job history must be paginated.'); },
        listJobsForWorkflowRunAttempt: () => { throw new Error('Attempt jobs must be paginated.'); },
        reRunJobForWorkflowRun: async ({ job_id }) => {
            state.requests.push(job_id);
            if (options.onRetry) return options.onRetry(state, job_id);
            const old = state.jobs.find(job => job.id === job_id);
            state.run.run_attempt++;
            state.run.conclusion = 'success';
            state.jobs.push({ ...old, id: old.id + 1000, run_attempt: state.run.run_attempt, conclusion: 'success' });
        }
    };
    const checks = { listAnnotations: () => { throw new Error('Annotations must be paginated.'); } };
    const github = {
        rest: { actions, checks, repos: { getCommit: async () => ({ data: { sha: options.tagSha ?? source.head_sha } }) } },
        paginate: async (method, params) => {
            assert.equal(params.per_page, 100);
            if (method === actions.listJobsForWorkflowRun) {
                assert.equal(params.filter, 'all');
                return [...state.jobs];
            }
            if (method === actions.listJobsForWorkflowRunAttempt) {
                return options.attemptJobs ?? state.jobs.filter(job => job.run_attempt === params.attempt_number);
            }
            assert.equal(method, checks.listAnnotations);
            return options.annotations ?? allocationFailure;
        }
    };
    state.execute = () => monitor({
        github, core, context: { repo: { owner: 'owner', repo: 'repo' }, payload: { action: 'requested', workflow_run: source } },
        now: () => state.clock,
        sleep: async duration => {
            state.clock += duration;
            options.onSleep?.(state, ++state.polls);
        }
    });
    return state;
}

for (const platform of Object.keys(labels)) {
    test(`retries only the unallocated ${platform} build and follows its success`, async () => {
        const state = harness(Object.keys(labels).map(name =>
            build(name, 1, name === platform ? {} : { conclusion: 'success' })));
        await state.execute();
        assert.deepEqual(state.requests, [build(platform).id]);
        assert.deepEqual(state.failures, []);
        assert.match(state.logs.at(-1), /completed successfully/);
    });
}

test('preserves independent per-platform limits across manual and automatic attempts', async () => {
    const jobs = Array.from({ length: 5 }, (_, index) => build('mac', index + 1));
    jobs.push(build('mac', 0, { conclusion: 'skipped' }));
    jobs.push(build('windows'), build('linux'));
    // Include a repeated page boundary entry and unrelated jobs beyond a single API page.
    jobs.push(jobs[0], ...Array.from({ length: 101 }, (_, id) => ({ id: id + 5000, name: 'Other job' })));
    const state = harness(jobs, {
        run: { run_attempt: 5 },
        onRetry: (current, id) => {
            const old = current.jobs.find(job => job.id === id);
            const attempt = ++current.run.run_attempt;
            current.jobs.push({ ...old, id: 10000 + attempt, run_attempt: attempt });
        }
    });
    await state.execute();
    assert.equal(state.requests.length, 11);
    for (const platform of Object.keys(labels)) {
        const ids = new Set(state.jobs.filter(job => job.name === `Build ${platform}`).map(job => job.id));
        assert.equal(ids.size, platform === 'mac' ? 7 : 6);
    }
    assert.equal(state.failures.length, 1);
    assert.match(state.logs.join('\n'), /Execution limit reached/);
});

for (const [name, overrides, annotations] of [
    ['started build', { steps: [{ name: 'Build distribution', conclusion: 'failure' }] }],
    ['assigned runner', { runner_id: 123, runner_name: 'runner' }],
    ['unfamiliar runner', { labels: ['self-hosted'] }],
    ['waiting job', { status: 'queued', conclusion: null }],
    ['manual cancellation', {}, []],
    ['capacity notice alone', {}, [{ annotation_level: 'notice', message: 'Due to capacity constraints...' }]],
    ['actual test failure', { conclusion: 'failure', steps: [{ name: 'Tests', conclusion: 'failure' }] }]
]) {
    test(`does not retry: ${name}`, async () => {
        const state = harness([build('mac', 1, overrides)], { annotations });
        await state.execute();
        assert.deepEqual(state.requests, []);
        assert.equal(state.failures.length, 1);
    });
}

test('does not restart an infrastructure failure after another job was manually cancelled', async () => {
    const state = harness([build('mac'), build('windows', 1, { runner_id: 123 })]);
    await state.execute();
    assert.deepEqual(state.requests, []);
    assert.match(state.failures[0], /cancelled/);
});

test('still retries an allocation failure when another platform has a real build failure', async () => {
    const state = harness([build('mac'), build('windows', 1, {
        conclusion: 'failure', runner_id: 123, steps: [{ name: 'Tests', conclusion: 'failure' }]
    })], {
        onRetry: current => {
            current.run.run_attempt++;
            current.jobs.push(build('mac', 2, { conclusion: 'success' }));
        }
    });
    await state.execute();
    assert.deepEqual(state.requests, [build('mac').id]);
    assert.match(state.failures[0], /no build is eligible/);
});

test('leaves queued releases untouched when the observer deadline expires', async () => {
    const state = harness([build('mac')], { run: { status: 'queued', conclusion: null } });
    await state.execute();
    assert.deepEqual(state.requests, []);
    assert.equal(state.run.status, 'queued');
    assert.match(state.failures[0], /Observation limit/);
});

test('waits for both a new attempt and its job history after a successful retry request', async () => {
    const state = harness([build('mac')], {
        onRetry: () => {},
        onSleep: (current, poll) => {
            if (poll === 2) current.run.run_attempt = 2;
            if (poll === 3) {
                current.jobs.push(build('mac', 2, { conclusion: 'success' }));
                current.run.conclusion = 'success';
            }
        }
    });
    await state.execute();
    assert.equal(state.requests.length, 1);
    assert.equal(state.polls, 3);
    assert.deepEqual(state.failures, []);
});

test('waits for history to include an already completed manual retry', async () => {
    const retried = build('mac', 2, { conclusion: 'success' });
    const state = harness([build('mac')], {
        run: { run_attempt: 2 },
        attemptJobs: [retried],
        onSleep: current => { current.jobs.push(retried); current.run.conclusion = 'success'; }
    });
    await state.execute();
    assert.deepEqual(state.requests, []);
    assert.equal(state.polls, 1);
    assert.deepEqual(state.failures, []);
});

test('rechecks live state before requesting a retry', async () => {
    const state = harness([build('mac')], {
        onRead: (current, read) => {
            if (read === 3) current.run.status = 'in_progress';
        },
        onSleep: current => { current.run.status = 'completed'; current.run.conclusion = 'success'; }
    });
    await state.execute();
    assert.deepEqual(state.requests, []);
    assert.deepEqual(state.failures, []);
});

test('surfaces permission failures instead of treating them as a concurrent restart', async () => {
    const error = Object.assign(new Error('Resource not accessible by integration'), { status: 403 });
    const state = harness([build('mac')], { onRetry: () => { throw error; } });
    await assert.rejects(state.execute(), error);
    assert.equal(state.requests.length, 1);
});

test('surfaces authentication failures while reading the release', async () => {
    const error = Object.assign(new Error('Bad credentials'), { status: 401 });
    const state = harness([build('mac')], { onRead: () => { throw error; } });
    await assert.rejects(state.execute(), error);
    assert.deepEqual(state.requests, []);
});

test('observes a proven concurrent restart without sending another retry', async () => {
    const state = harness([build('mac')], {
        onRetry: current => {
            current.run.run_attempt++;
            current.run.status = 'in_progress';
            throw Object.assign(new Error('Run is no longer completed'), { status: 403 });
        },
        onSleep: current => {
            current.run.status = 'completed';
            current.run.conclusion = 'success';
            current.jobs.push(build('mac', 2, { conclusion: 'success' }));
        }
    });
    await state.execute();
    assert.equal(state.requests.length, 1);
    assert.deepEqual(state.failures, []);
});

for (const options of [{ run: { path: '.github/workflows/other.yml' } }, { tagSha: 'moved-tag' }]) {
    test(`rejects a mismatched release identity: ${JSON.stringify(options)}`, async () => {
        const state = harness([build('mac')], options);
        await assert.rejects(state.execute(), /identity|original commit/);
        assert.deepEqual(state.requests, []);
    });
}
