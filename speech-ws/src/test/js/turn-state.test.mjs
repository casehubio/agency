import { describe, it, expect } from 'vitest';
import { checkTurnFinished, shouldArmSafetyTimer } from '../../main/resources/META-INF/resources/avatar-state.mjs';

describe('checkTurnFinished', () => {
  it('returns false when turnComplete is not set', () => {
    expect(checkTurnFinished(false, new Set([0, 1]), new Set([0, 1]))).toBe(false);
  });

  it('returns true when all audio segments are played', () => {
    expect(checkTurnFinished(true, new Set([0, 1]), new Set([0, 1]))).toBe(true);
  });

  it('returns false when not all audio segments are played', () => {
    expect(checkTurnFinished(true, new Set([0, 1, 2]), new Set([0, 2]))).toBe(false);
  });

  it('returns true when no segments have audio', () => {
    expect(checkTurnFinished(true, new Set(), new Set())).toBe(true);
  });
});

describe('shouldArmSafetyTimer', () => {
  it('arms when turnComplete and hasAudio', () => {
    expect(shouldArmSafetyTimer(true, true)).toBe(true);
  });

  it('does not arm when turnComplete but no audio', () => {
    expect(shouldArmSafetyTimer(true, false)).toBe(false);
  });

  it('does not arm when not turnComplete', () => {
    expect(shouldArmSafetyTimer(false, true)).toBe(false);
  });
});
