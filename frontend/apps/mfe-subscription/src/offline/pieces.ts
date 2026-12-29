import { compressImage, MAX_PIECE_BYTES } from '@skyrocket/offline';

/** Pourquoi une pièce n'est pas gardée : trop lourde, photo illisible, format autre que photo ou PDF. */
export type PieceRefusal = 'tooLarge' | 'unreadable' | 'format';

export class PieceRefusedError extends Error {
  constructor(readonly reason: PieceRefusal) {
    super(`Pièce refusée : ${reason}.`);
    this.name = 'PieceRefusedError';
  }
}

export interface PreparedPiece {
  content: Blob;
  fileName: string;
  mimeType: string;
}

/** Photo recompressée en JPEG (nom en .jpg) sauf déjà légère, PDF gardé tel quel ; 10 Mo au plus une fois préparée. */
export async function preparePiece(file: File): Promise<PreparedPiece> {
  let prepared: PreparedPiece;
  if (file.type === 'application/pdf') {
    prepared = { content: file, fileName: file.name, mimeType: file.type };
  } else if (file.type.startsWith('image/')) {
    const content = await compressImage(file).catch(() => {
      throw new PieceRefusedError('unreadable');
    });
    prepared =
      content === file
        ? { content, fileName: file.name, mimeType: file.type }
        : { content, fileName: `${file.name.replace(/\.[^.]*$/, '') || 'photo'}.jpg`, mimeType: 'image/jpeg' };
  } else {
    throw new PieceRefusedError('format');
  }
  if (prepared.content.size > MAX_PIECE_BYTES) {
    throw new PieceRefusedError('tooLarge');
  }
  return prepared;
}
