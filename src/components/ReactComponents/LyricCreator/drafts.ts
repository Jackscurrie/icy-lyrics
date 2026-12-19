import { dbPromise, ObjectStores, type CreatorDraftRecord } from "../../../utils/db.ts";
import { createCreatorId, normalizeCreatorSource, type CreatorProject } from "./model.ts";
import { normalizeCreatorArtworkUrl } from "./draftArtwork.ts";

export interface CreatorDraftSongSnapshot {
  uri: string;
  name: string;
  artists: string[];
  album: string;
  coverUrl: string;
}

export interface CreatorDraftSongGroup {
  /** Stable exact Spotify URI, or a normalized metadata identity. */
  id: string;
  uri: string;
  name: string;
  artists: string[];
  album: string;
  coverUrl: string;
  updatedAt: number;
  drafts: CreatorDraftRecord[];
}

type DraftProjectMetadata = {
  name?: unknown;
  artists?: unknown;
  albums?: unknown;
  spotifyTrackId?: unknown;
};

type DraftProjectShape = {
  uri?: unknown;
  metadata?: DraftProjectMetadata;
};

function stringValue(value: unknown): string {
  return typeof value === "string" ? value.trim() : "";
}

function stringArray(value: unknown): string[] {
  return Array.isArray(value) ? value.map(stringValue).filter(Boolean) : [];
}

function projectShape(record: CreatorDraftRecord): DraftProjectShape {
  return record.project !== null && typeof record.project === "object"
    ? (record.project as DraftProjectShape)
    : {};
}

function spotifyTrackUri(value: unknown): string {
  const candidate = stringValue(value);
  if (candidate.startsWith("spotify:local:")) return candidate;
  if (/^spotify:track:[A-Za-z0-9]+$/u.test(candidate)) return candidate;
  if (/^[A-Za-z0-9]{22}$/u.test(candidate)) return `spotify:track:${candidate}`;
  return "";
}

function normalizeIdentityPart(value: string): string {
  return value.normalize("NFKC").trim().replace(/\s+/gu, " ").toLocaleLowerCase();
}

function songSnapshotForRecord(record: CreatorDraftRecord): CreatorDraftSongSnapshot {
  const project = projectShape(record);
  const metadata = project.metadata ?? {};
  const projectUri = spotifyTrackUri(project.uri) || spotifyTrackUri(record.uri) || spotifyTrackUri(metadata.spotifyTrackId);
  const storedSong = record.song && (!projectUri || !record.song.uri || record.song.uri === projectUri) ? record.song : undefined;
  const artists =
    stringArray(storedSong?.artists).length > 0
      ? stringArray(storedSong?.artists)
      : stringArray(metadata.artists);
  const albums = stringArray(metadata.albums);
  const uri =
    projectUri || spotifyTrackUri(storedSong?.uri);

  return {
    uri,
    name: stringValue(storedSong?.name) || stringValue(metadata.name) || record.name || "Untitled",
    artists,
    album: stringValue(storedSong?.album) || albums[0] || "",
    coverUrl: normalizeCreatorArtworkUrl(storedSong?.coverUrl),
  };
}

function metadataIdentity(song: CreatorDraftSongSnapshot, recordId: string): string {
  const name = normalizeIdentityPart(song.name === "Untitled" ? "" : song.name);
  const artists = song.artists.map(normalizeIdentityPart).filter(Boolean).sort().join("\u001f");
  const album = normalizeIdentityPart(song.album);
  if (!name && !artists && !album) return `draft:${recordId}`;
  return `metadata:${JSON.stringify([name, artists, album])}`;
}

export function creatorDraftSongIdentity(record: CreatorDraftRecord): string {
  const song = songSnapshotForRecord(record);
  return song.uri || metadataIdentity(song, record.id);
}

/**
 * Builds the song-first model used by the draft-library overlay. Both groups
 * and their drafts are newest-first, while old schema-v2 draft records are
 * handled without an IndexedDB rewrite.
 */
export function groupCreatorDraftsBySong(
  records: readonly CreatorDraftRecord[]
): CreatorDraftSongGroup[] {
  const groups = new Map<string, CreatorDraftSongGroup>();

  for (const record of records) {
    const song = songSnapshotForRecord(record);
    const id = song.uri || metadataIdentity(song, record.id);
    const existing = groups.get(id);
    if (!existing) {
      groups.set(id, {
        id,
        ...song,
        updatedAt: record.updatedAt,
        drafts: [record],
      });
      continue;
    }

    existing.drafts.push(record);
    if (record.updatedAt > existing.updatedAt) {
      existing.updatedAt = record.updatedAt;
      // The newest save has the freshest user-facing metadata. Preserve an
      // older cover only when that save did not include one.
      existing.uri = song.uri || existing.uri;
      existing.name = song.name || existing.name;
      existing.artists = song.artists.length > 0 ? song.artists : existing.artists;
      existing.album = song.album || existing.album;
      existing.coverUrl = song.coverUrl || existing.coverUrl;
    } else if (!existing.coverUrl && song.coverUrl) {
      existing.coverUrl = song.coverUrl;
    }
  }

  return [...groups.values()]
    .map((group) => ({
      ...group,
      drafts: [...group.drafts].sort(
        (left, right) => right.updatedAt - left.updatedAt || left.id.localeCompare(right.id)
      ),
    }))
    .sort((left, right) => right.updatedAt - left.updatedAt || left.name.localeCompare(right.name));
}

export async function saveCreatorDraft(
  project: CreatorProject,
  draftId?: string,
  song?: Partial<CreatorDraftSongSnapshot>
): Promise<CreatorDraftRecord> {
  const database = await dbPromise;
  const id = draftId ?? createCreatorId("draft");
  const previous = await database.get(ObjectStores.CreatorDrafts, id);
  const projectUri = spotifyTrackUri(project.uri) || spotifyTrackUri(project.metadata.spotifyTrackId);
  // A stale selected track or a reused draft ID must not attach another song's
  // art to the current project. Saves for the same song retain the old cover.
  const matchingSong = song && (!projectUri || !song.uri || song.uri === projectUri) ? song : undefined;
  const previousSong = previous?.song && (!projectUri || previous.song.uri === projectUri) ? previous.song : undefined;
  const now = Date.now();
  const record: CreatorDraftRecord = {
    id,
    uri: project.uri,
    name: project.metadata.name || "Untitled lyric draft",
    createdAt: previous?.createdAt ?? now,
    updatedAt: now,
    ...(matchingSong || previousSong
      ? {
          song: {
            uri: stringValue(matchingSong?.uri) || previousSong?.uri || project.uri,
            name: stringValue(matchingSong?.name) || previousSong?.name || project.metadata.name,
            artists:
              stringArray(matchingSong?.artists).length > 0
                ? stringArray(matchingSong?.artists)
                : (previousSong?.artists ?? project.metadata.artists),
            album:
              stringValue(matchingSong?.album) || previousSong?.album || project.metadata.albums[0] || "",
            coverUrl: normalizeCreatorArtworkUrl(matchingSong?.coverUrl) || normalizeCreatorArtworkUrl(previousSong?.coverUrl),
          },
        }
      : {}),
    project: structuredClone(project),
  };
  await database.put(ObjectStores.CreatorDrafts, record);
  return record;
}

export async function getCreatorDraft(id: string): Promise<CreatorDraftRecord | null> {
  return (await (await dbPromise).get(ObjectStores.CreatorDrafts, id)) ?? null;
}

export async function listCreatorDrafts(): Promise<CreatorDraftRecord[]> {
  return (await (await dbPromise).getAll(ObjectStores.CreatorDrafts)).sort(
    (left, right) => right.updatedAt - left.updatedAt
  );
}

/** The Creator toolbar only needs a count. Avoid cloning all the saved words
 * and timing data into memory until someone actually opens the library. */
export async function countCreatorDrafts(): Promise<number> {
  return (await dbPromise).count(ObjectStores.CreatorDrafts);
}

export async function listCreatorDraftSummaries(): Promise<CreatorDraftRecord[]> {
  // Store only metadata in the open dialog. Opening a draft reads its project
  // by ID, so keeping a second copy of every project is unnecessary.
  const records = await (await dbPromise).getAll(ObjectStores.CreatorDrafts);
  return records.map(record => ({ ...record, song: songSnapshotForRecord(record), project: undefined }));
}

/** Update artwork only, keeping draft edits and their saved ordering untouched. */
export async function persistCreatorDraftArtwork(
  uri: string,
  coverUrl: string,
  draftIds?: readonly string[]
): Promise<void> {
  const normalized = normalizeCreatorArtworkUrl(coverUrl);
  if (!uri || !normalized) return;
  const transaction = (await dbPromise).transaction(ObjectStores.CreatorDrafts, "readwrite");
  const records = draftIds
    ? await Promise.all(draftIds.map(id => transaction.store.get(id)))
    : await transaction.store.getAll();
  for (const record of records) {
    if (!record) continue;
    const song = songSnapshotForRecord(record);
    if (song.uri !== uri || song.coverUrl === normalized) continue;
    await transaction.store.put({ ...record, song: { ...song, coverUrl: normalized } });
  }
  await transaction.done;
}

export async function removeCreatorDraft(id: string): Promise<void> {
  await (await dbPromise).delete(ObjectStores.CreatorDrafts, id);
}

export function projectFromDraft(record: CreatorDraftRecord): CreatorProject {
  const project = structuredClone(record.project) as CreatorProject;
  project.source = normalizeCreatorSource(project.source);
  return project;
}

export async function loadCreatorDraft(id: string): Promise<{
  record: CreatorDraftRecord;
  project: CreatorProject;
}> {
  if (!id) throw new Error("Choose a saved draft first.");
  const record = await getCreatorDraft(id);
  if (!record) throw new Error("That saved draft no longer exists.");
  return { record, project: projectFromDraft(record) };
}
