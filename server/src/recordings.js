// Rolling archive of the kitchen tablet's raw voice-add clips
// (routes/voice.js), kept for spot-checking STT quality — the request itself
// only needs the audio transiently to transcribe it. Lives on its own dir
// (RECORDINGS_DIR), separate from UPLOAD_DIR/media.js, since UPLOAD_DIR is
// served publicly at /uploads and these clips shouldn't be.
import fs from 'fs';
import path from 'path';
import { nanoid } from 'nanoid';
import { EXT_BY_CONTENT_TYPE } from './whisper.js';

const RECORDINGS_DIR = process.env.RECORDINGS_DIR || path.resolve('data/recordings');
const MAX_RECORDINGS = parseInt(process.env.RECORDINGS_MAX || '10', 10);
fs.mkdirSync(RECORDINGS_DIR, { recursive: true });

export function saveRecording(buffer, contentType = 'audio/wav') {
  const ext = EXT_BY_CONTENT_TYPE[contentType] || 'wav';
  const stamp = new Date().toISOString().replace(/[:.]/g, '-');
  const file = `${stamp}-${nanoid(6)}.${ext}`;
  try {
    fs.writeFileSync(path.join(RECORDINGS_DIR, file), buffer);
    pruneOldRecordings();
  } catch (err) {
    console.warn('[boet] saveRecording failed:', err.message || err);
  }
}

function pruneOldRecordings() {
  const files = fs
    .readdirSync(RECORDINGS_DIR)
    .map((name) => {
      const filePath = path.join(RECORDINGS_DIR, name);
      return { filePath, mtimeMs: fs.statSync(filePath).mtimeMs };
    })
    .sort((a, b) => b.mtimeMs - a.mtimeMs);
  for (const { filePath } of files.slice(MAX_RECORDINGS)) {
    fs.unlinkSync(filePath);
  }
}
