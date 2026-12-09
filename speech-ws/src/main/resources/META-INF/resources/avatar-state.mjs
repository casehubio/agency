export function checkTurnFinished(turnComplete, segmentsWithAudio, turnAudioPlayed) {
  if (!turnComplete) return false;
  for (const idx of segmentsWithAudio) {
    if (!turnAudioPlayed.has(idx)) return false;
  }
  return true;
}

export function shouldArmSafetyTimer(turnComplete, hasAudioSegments) {
  return turnComplete && hasAudioSegments;
}
