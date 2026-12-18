const { setTimeout: delay } = require('node:timers/promises');

const BUILD_LABELS = new Map([
    ['Build windows', 'windows-latest'],
    ['Build linux', 'ubuntu-latest'],
    ['Build mac', 'macos-latest']
]);
const ALLOCATION_FAILURE = 'The job was not acquired by Runner of type hosted even after multiple attempts';
const MAX_EXECUTIONS = 6;

function ineligibleReason(job, label) {
    if (!job) return 'Build job is missing.';
    if (job.status !== 'completed') return 'Build is still waiting or running.';
    if (job.conclusion === 'success') return 'Already successful.';
    if (!['failure', 'cancelled', 'timed_out'].includes(job.conclusion)) return `Not retryable: ${job.conclusion}.`;
    if (!job.labels.includes(label)) return 'Unexpected runner label.';
    if ((job.runner_id !== 0 && job.runner_id !== null) || job.runner_name
            || !Array.isArray(job.steps) || job.steps.length !== 0) {
        return 'Runner assigned or build steps already present.';
    }
    return null;
}

async function inspectBuilds(github, params, jobs) {
    return Promise.all([...BUILD_LABELS].map(async ([name, label]) => {
        const history = [...new Map(jobs.filter(job => job.name === name).map(job => [job.id, job])).values()]
            .sort((left, right) => right.run_attempt - left.run_attempt || right.id - left.id);
        const job = history[0];
        const executions = history.filter(entry => entry.conclusion !== 'skipped').length;
        let reason = ineligibleReason(job, label);
        let allocationFailure = false;
        if (reason === null) {
            const check = /\/check-runs\/(\d+)$/.exec(job.check_run_url);
            if (!check) throw new Error(`Missing check run for ${name}.`);
            const annotations = await github.paginate(github.rest.checks.listAnnotations,
                { ...params, check_run_id: Number(check[1]), per_page: 100 });
            allocationFailure = annotations.some(annotation => annotation.annotation_level === 'failure'
                && annotation.message.trim() === ALLOCATION_FAILURE);
            if (!allocationFailure) reason = 'No confirmed hosted runner allocation failure.';
        }
        if (allocationFailure && executions >= MAX_EXECUTIONS) reason = 'Execution limit reached.';
        return { name, job, executions, allocationFailure, reason };
    }));
}

module.exports = async function monitor({ github, context, core, now = Date.now, sleep = delay }) {
    const source = context.payload.workflow_run;
    if (context.payload.action !== 'requested' || !source?.head_branch?.startsWith('v')) {
        throw new Error('Expected the initial request for a tag-based Release run.');
    }
    const params = { ...context.repo, request: { timeout: 30000 } };
    const runParams = { ...params, run_id: source.id };
    const deadline = now() + 355 * 60 * 1000;
    let pending;
    let states = [];

    async function readRun() {
        const { data: run } = await github.rest.actions.getWorkflowRun(runParams);
        if (run.id !== source.id || run.path !== '.github/workflows/release.yml' || run.event !== 'push'
                || run.head_repository?.full_name !== `${context.repo.owner}/${context.repo.repo}`
                || run.head_sha !== source.head_sha || run.head_branch !== source.head_branch) {
            throw new Error('Release run identity does not match the originating repository, tag and commit.');
        }
        return run;
    }

    async function finish(message, success = false) {
        await core.summary.addHeading('Release runner monitoring')
            .addLink('Release run', source.html_url)
            .addRaw(`\n\n${message}\n\n`)
            .addTable([
                [{ data: 'Platform job', header: true }, { data: 'Executions', header: true },
                    { data: 'Last decision', header: true }],
                ...states.map(state => [state.name, `${state.executions}/${MAX_EXECUTIONS}`,
                    state.reason ?? 'Confirmed runner allocation failure.'])
            ]).write();
        if (success) core.info(message);
        else core.setFailed(message);
        return true;
    }

    async function requestRetry(candidate, run) {
        const current = await readRun();
        if (current.status !== 'completed' || current.run_attempt !== run.run_attempt || now() >= deadline) return;
        try {
            await github.rest.actions.reRunJobForWorkflowRun({ ...params, job_id: candidate.job.id });
        } catch (error) {
            if (![403, 409, 422].includes(error.status)) throw error;
            const concurrent = await readRun();
            if (concurrent.status === 'completed' && concurrent.run_attempt === run.run_attempt) throw error;
            core.info('Release changed during the retry request; observing the concurrent attempt.');
            return;
        }
        pending = { name: candidate.name, attempt: run.run_attempt };
        core.info(`Requested execution ${candidate.executions + 1}/${MAX_EXECUTIONS} for ${candidate.name}.`);
    }

    async function inspectCompletedRun(run) {
        const jobs = await github.paginate(github.rest.actions.listJobsForWorkflowRun,
            { ...runParams, filter: 'all', per_page: 100 });
        // A successful POST may precede both the run update and the new job appearing in the API.
        if (pending && !jobs.some(job => job.name === pending.name && job.run_attempt > pending.attempt)) return false;
        if (jobs.some(job => job.run_attempt > run.run_attempt)) return false;
        const attemptJobs = await github.paginate(github.rest.actions.listJobsForWorkflowRunAttempt,
            { ...runParams, attempt_number: run.run_attempt, per_page: 100 });
        if (attemptJobs.length === 0 || attemptJobs.some(job => job.status !== 'completed'
                || !jobs.some(entry => entry.id === job.id))) return false;
        pending = undefined;
        states = await inspectBuilds(github, params, jobs);
        if (run.conclusion === 'success') return finish('Release completed successfully.', true);
        const unconfirmedCancellation = jobs.some(job => job.run_attempt === run.run_attempt
            && job.conclusion === 'cancelled'
            && !states.some(state => state.job?.id === job.id && state.allocationFailure));
        if (unconfirmedCancellation) {
            return finish('Release cancelled without a confirmed runner allocation failure; no restart requested.');
        }
        for (const state of states) {
            core.info(`${state.name}: ${state.executions}/${MAX_EXECUTIONS}; ${state.reason ?? 'eligible for retry'}`);
        }
        const candidate = states.filter(state => state.reason === null)
            .sort((left, right) => left.executions - right.executions)[0];
        if (!candidate) return finish('Release unsuccessful; no build is eligible for another automatic retry.');
        await requestRetry(candidate, run);
        return false;
    }

    await readRun();
    const { data: tagCommit } = await github.rest.repos.getCommit(
        { ...params, ref: `refs/tags/${source.head_branch}` });
    if (tagCommit.sha !== source.head_sha) throw new Error('Release tag no longer points to the original commit.');
    core.info('Monitoring this release only; the observer stops within six hours without cancelling release jobs.');

    while (now() < deadline) {
        const run = await readRun();
        if (run.status === 'completed' && (!pending || run.run_attempt > pending.attempt)
                && await inspectCompletedRun(run)) return;
        await sleep(60000);
    }
    return finish('Observation limit reached. Waiting or running release jobs have not been cancelled.');
};
