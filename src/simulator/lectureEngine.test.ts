import test from 'node:test';
import assert from 'node:assert/strict';
import {
  SIMULATED_YOUTUBE_FEED,
  buildSearchTargets,
  createInitialSimulatorState,
  findMatchingLectureNode,
  formatCountdown,
  handlePrimaryLaunch,
  handleServiceToggle,
  handleStopSession,
  handleTimerTick,
  isOverlayActive,
} from './lectureEngine';

test('formatCountdown formats seconds cleanly into MM:SS', () => {
  assert.equal(formatCountdown(0), '00:00');
  assert.equal(formatCountdown(-4), '00:00');
  assert.equal(formatCountdown(10), '00:10');
  assert.equal(formatCountdown(300), '05:00');
  assert.equal(formatCountdown(65), '01:05');
});

test('one-button flow redirects to settings when service is disabled, then auto-starts when enabled', () => {
  const initial = createInitialSimulatorState('TEN_SECONDS', 'Квантовая физика');
  const afterLaunch = handlePrimaryLaunch(initial);

  assert.equal(afterLaunch.phase, 'WAITING_FOR_SERVICE');
  assert.equal(afterLaunch.screen, 'ACCESSIBILITY_SETTINGS');
  assert.equal(afterLaunch.pendingAutoStart, true);
  assert.equal(afterLaunch.toastMessage, 'Включите службу в списке');
  assert.equal(isOverlayActive(afterLaunch.phase), false);

  const afterEnable = handleServiceToggle(afterLaunch, true);
  assert.equal(afterEnable.isServiceEnabled, true);
  assert.equal(afterEnable.pendingAutoStart, false);
  assert.equal(afterEnable.phase, 'LOCKED_COUNTDOWN');
  assert.equal(afterEnable.remainingSeconds, 10);
  assert.equal(isOverlayActive(afterEnable.phase), true);
});

test('countdown transitions to AUTO_LAUNCHING on YouTube while keeping overlay active', () => {
  let state = createInitialSimulatorState('TEN_SECONDS', 'Математический анализ');
  state = handleServiceToggle(state, true);
  state = handlePrimaryLaunch(state);

  for (let i = 0; i < 10; i++) {
    state = handleTimerTick(state);
  }

  assert.equal(state.remainingSeconds, 0);
  assert.equal(state.phase, 'AUTO_LAUNCHING');
  assert.equal(state.screen, 'YOUTUBE');
  assert.equal(isOverlayActive(state.phase), true);
});

test('findMatchingLectureNode prioritizes user keyword before fallback Play buttons', () => {
  assert.deepEqual(buildSearchTargets('  Графы  '), [
    'Графы',
    'Play',
    'Воспроизвести',
    'Смотреть',
  ]);

  const keywordMatch = findMatchingLectureNode(SIMULATED_YOUTUBE_FEED, 'Математический');
  assert.ok(keywordMatch);
  assert.equal(keywordMatch.node.id, 'lec-calculus');
  assert.equal(keywordMatch.matchedToken, 'Математический');

  const fallbackMatch = findMatchingLectureNode(SIMULATED_YOUTUBE_FEED, '');
  assert.ok(fallbackMatch);
  assert.equal(fallbackMatch.matchedToken, 'Play');
});

test('stop session and service disconnect immediately release lock overlay', () => {
  let state = createInitialSimulatorState('FIVE_MINUTES', '');
  state = handleServiceToggle(state, true);
  state = handlePrimaryLaunch(state);
  assert.equal(state.remainingSeconds, 300);
  assert.equal(isOverlayActive(state.phase), true);

  const stopped = handleStopSession(state);
  assert.equal(stopped.phase, 'IDLE');
  assert.equal(isOverlayActive(stopped.phase), false);

  const disconnected = handleServiceToggle(state, false);
  assert.equal(disconnected.phase, 'ERROR');
  assert.equal(isOverlayActive(disconnected.phase), false);
  assert.ok(disconnected.errorMessage);
});
