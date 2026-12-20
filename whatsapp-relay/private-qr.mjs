import { writeFile, rename, unlink } from 'node:fs/promises';

/** Serializes private QR writes so a delayed encoder cannot undo cancellation. */
export class PrivateQrFile {
  constructor(path) { this.path = path; this.generation = 0; this.pending = Promise.resolve(); }
  replace(value, encode, isCurrent = () => true) {
    const generation = ++this.generation;
    this.pending = this.pending.catch(() => {}).then(async () => {
      const bytes = await encode(value);
      if (generation !== this.generation || !isCurrent()) return false;
      await writeFile(this.path + '.tmp', bytes, { mode: 0o600 });
      if (generation !== this.generation || !isCurrent()) { await unlink(this.path + '.tmp').catch(() => {}); return false; }
      await rename(this.path + '.tmp', this.path);
      return generation === this.generation && isCurrent();
    });
    return this.pending;
  }
  clear() {
    ++this.generation;
    this.pending = this.pending.catch(() => {}).then(async () => {
      for (const path of [this.path, this.path + '.tmp']) {
        try { await unlink(path); } catch (error) { if (error.code !== 'ENOENT') throw error; }
      }
    });
    return this.pending;
  }
}
