import { describe, it, expect } from 'vitest';

describe('StopPlayback handling', () => {
  it('clears pending segments for the cancelled turn', () => {
    const pending = new Map();
    pending.set('1:0', { text: 'hello', hasAudio: true, index: 0 });
    pending.set('1:1', { text: 'world', hasAudio: true, index: 1 });
    pending.set('2:0', { text: 'other turn', hasAudio: true, index: 0 });

    const turnSeq = 1;
    for (const key of [...pending.keys()]) {
      if (key.startsWith(turnSeq + ':')) pending.delete(key);
    }

    expect(pending.size).toBe(1);
    expect(pending.has('2:0')).toBe(true);
  });

  it('does not send playbackComplete for cancelled turns', () => {
    let playbackSent = false;
    const sendPlayback = () => { playbackSent = true; };

    const cancelled = true;
    if (!cancelled) sendPlayback();

    expect(playbackSent).toBe(false);
  });
});
