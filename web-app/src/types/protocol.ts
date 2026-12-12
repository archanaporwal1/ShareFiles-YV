export interface FileMetadataDto {
  id: string;
  fileName: string;
  mimeType: string;
  sizeBytes: number;
  sha256: string;
  isFolderArchive?: boolean;
}

export interface DataChannelPacketHeader {
  type: 'offer' | 'accept' | 'reject' | 'file-start' | 'file-end' | 'text-snippet' | 'complete';
  sessionId: string;
  fileId?: string;
  fileName?: string;
  mimeType?: string;
  sizeBytes?: number;
  sha256?: string;
  textSnippet?: string;
  senderAlias?: string;
  senderId?: string;
  files?: FileMetadataDto[];
}

export interface TransferHistoryRecord {
  id: string;
  fileName: string;
  sizeBytes: number;
  direction: 'SEND' | 'RECEIVE';
  peerAlias: string;
  sha256: string;
  timestampMs: number;
  textSnippet?: string;
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  const kb = bytes / 1024;
  if (kb < 1024) return `${kb.toFixed(1)} KB`;
  const mb = kb / 1024;
  if (mb < 1024) return `${mb.toFixed(2)} MB`;
  return `${(mb / 1024).toFixed(2)} GB`;
}
