/** Plus grand côté d'une photo gardée sur l'appareil, en pixels (§8.5, données mobiles). */
export const MAX_SIDE = 1600;
/** Qualité JPEG du réencodage. */
export const JPEG_QUALITY = 0.8;
/** Poids maximal d'une pièce, comme le dépôt du serveur. */
export const MAX_PIECE_BYTES = 10 * 1024 * 1024;
/** Poids jusqu'auquel une photo JPEG ou PNG déjà dans les dimensions est gardée telle quelle, sans réencodage. */
export const KEEP_AS_IS_BYTES = 1536 * 1024;
/** Formats acceptés tels quels par le dépôt des pièces du serveur. */
const KEPT_TYPES = new Set(['image/jpeg', 'image/png']);

export interface DecodedImage {
  width: number;
  height: number;
  image: CanvasImageSource;
  close(): void;
}

/** Décodage et encodage d'une image ; injectables pour les tests, le navigateur par défaut. */
export interface ImageCodec {
  decode(file: Blob): Promise<DecodedImage>;
  encode(image: CanvasImageSource, size: { width: number; height: number }, quality: number): Promise<Blob>;
}

/** Dimensions ramenées dans un carré de maxSide de côté, proportions gardées ; jamais agrandies. */
export function fitWithin(width: number, height: number, maxSide: number): { width: number; height: number } {
  const scale = Math.min(1, maxSide / Math.max(width, height));
  return { width: Math.max(1, Math.round(width * scale)), height: Math.max(1, Math.round(height * scale)) };
}

const browserCodec: ImageCodec = {
  async decode(file) {
    const bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' });
    return { width: bitmap.width, height: bitmap.height, image: bitmap, close: () => bitmap.close() };
  },
  async encode(image, { width, height }, quality) {
    if (typeof OffscreenCanvas !== 'undefined') {
      const canvas = new OffscreenCanvas(width, height);
      const context = canvas.getContext('2d');
      if (!context) {
        throw new Error('Canvas 2D indisponible.');
      }
      context.drawImage(image, 0, 0, width, height);
      return canvas.convertToBlob({ type: 'image/jpeg', quality });
    }
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const context = canvas.getContext('2d');
    if (!context) {
      throw new Error('Canvas 2D indisponible.');
    }
    context.drawImage(image, 0, 0, width, height);
    return new Promise<Blob>((resolve, reject) =>
      canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new Error('Encodage JPEG impossible.'))), 'image/jpeg', quality),
    );
  },
};

/**
 * Photo réencodée en JPEG, plus grand côté ramené à 1600 px, qualité 0,8 : une photo de téléphone passe de plusieurs
 * mégaoctets à quelques centaines de kilooctets avant d'être gardée puis envoyée. Une photo JPEG ou PNG déjà dans ces
 * dimensions et légère (1,5 Mo au plus) est rendue telle quelle : la réencoder ne ferait que lui ôter de la netteté.
 * Rejette si l'image ne se décode pas.
 */
export async function compressImage(
  file: Blob,
  options: { maxSide?: number; quality?: number; codec?: ImageCodec } = {},
): Promise<Blob> {
  const { maxSide = MAX_SIDE, quality = JPEG_QUALITY, codec = browserCodec } = options;
  const decoded = await codec.decode(file);
  try {
    if (KEPT_TYPES.has(file.type) && file.size <= KEEP_AS_IS_BYTES && Math.max(decoded.width, decoded.height) <= maxSide) {
      return file;
    }
    return await codec.encode(decoded.image, fitWithin(decoded.width, decoded.height, maxSide), quality);
  } finally {
    decoded.close();
  }
}
