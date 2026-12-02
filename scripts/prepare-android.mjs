// Restore hand-written app sources on top of `tauri android init`'s generated project.
import { cpSync, readFileSync, writeFileSync } from 'node:fs';

const tauri = new URL('../src-tauri/', import.meta.url);
const app = new URL('gen/android/app/', tauri);
const gradle = new URL('build.gradle.kts', app);
const config = readFileSync(gradle, 'utf8');
const applicationId = /^(\s*applicationId\s*=\s*)"(?:com\.digal\.rentease|com\.rentease\.app)"/m;
if (!applicationId.test(config)) {
  throw new Error('Unexpected Android applicationId. Check the generated Gradle file before packaging.');
}
const pinned = config.replace(applicationId, '$1"com.rentease.app"');
if (pinned !== config) writeFileSync(gradle, pinned);
cpSync(new URL('android-overlay/', tauri), new URL('src/main/', app), { recursive: true });
