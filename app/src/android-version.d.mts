export const MAX_VERSION_CODE: number;
export const ANDROID_APPLICATION_ID: string;
export const ANDROID_REPOSITORY: string;
export interface StableVersion { version: string; major: number; minor: number; patch: number; code: number }
export function parseStableVersion(value: unknown): StableVersion | null;
export function versionFromTag(tag: unknown): StableVersion | null;
export function versionCode(version: string): number;
export function compareVersions(left: string, right: string): number;
export function isCandidateUpdate(installedVersion: string, installedCode: number, candidateVersion: string, candidateCode: number): boolean;
export function androidAssetName(version: string): string;
export function androidChecksumName(version: string): string;
export function androidDownloadUrl(version: string): string;
export function androidChecksumUrl(version: string): string;
