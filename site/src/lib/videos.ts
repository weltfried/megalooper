// The videos on the homepage and on /videos/, from src/videos.json. A video
// without its YouTube ID yet is left out of both. A mistake in the list stops
// the build.

import fs from 'node:fs';
import path from 'node:path';
import list from '../videos.json';

export interface Video {
  slug: string;        // its address: /videos/#slug
  title: string;
  text: string;
  youtube: string;     // the video's ID, the end of its youtu.be link, or ''
  length: string;      // m:ss
  date: string;        // when the set was played, YYYY-MM-DD
  tags: string[];
  poster: string;      // in public/media/, 1440 x 900
  note?: string;
}

const all = list as Video[];
const bad = (what: string): never => { throw new Error(`videos.json: ${what}`); };

all.forEach((v, i) => {
  if (!/^[a-z0-9-]+$/.test(v.slug)) bad(`"${v.slug}" is not a slug (a-z, 0-9 and -)`);
  if (all.findIndex((o) => o.slug === v.slug) !== i) bad(`two videos are called "${v.slug}"`);
  if (v.youtube && !/^[\w-]{11}$/.test(v.youtube)) bad(`${v.slug}: youtube is the 11-character ID, not "${v.youtube}"`);
  if (!/^\d{4}-\d\d-\d\d$/.test(v.date)) bad(`${v.slug}: date is YYYY-MM-DD`);
  if (!v.poster || !fs.existsSync(path.join(process.cwd(), 'public', 'media', v.poster))) bad(`${v.slug}: no public/media/${v.poster}`);
});
// Newest first; videos of one day keep the list's order.
export const videos = all.filter((v) => v.youtube).sort((a, b) => b.date.localeCompare(a.date));
// The homepage's row.
export const latest = videos.slice(0, 3);
