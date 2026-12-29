import { describe, expect, it } from 'vitest';
import { compressImage, fitWithin, type ImageCodec } from './images';

/** Décodeur et encodeur factices : ils notent ce qu'on leur demande au lieu de dessiner. */
function fakeCodec(width: number, height: number) {
  const calls: { width: number; height: number; quality: number }[] = [];
  const codec: ImageCodec = {
    decode: async () => ({ width, height, image: {} as CanvasImageSource, close: () => undefined }),
    encode: async (_image, size, quality) => {
      calls.push({ ...size, quality });
      return new Blob([new Uint8Array(100)], { type: 'image/jpeg' });
    },
  };
  return { codec, calls };
}

describe('compression des photos', () => {
  it('le_plus_grand_cote_est_ramene_a_1600', async () => {
    const { codec, calls } = fakeCodec(4000, 3000);

    const compressed = await compressImage(new Blob([new Uint8Array(5_000)], { type: 'image/png' }), { codec });

    expect(calls).toEqual([{ width: 1600, height: 1200, quality: 0.8 }]);
    expect(compressed.type).toBe('image/jpeg');
    expect(fitWithin(3000, 4000, 1600)).toEqual({ width: 1200, height: 1600 });
    expect(fitWithin(1601, 3, 1600)).toEqual({ width: 1600, height: 3 });
  });

  it('une_petite_image_n_est_pas_agrandie', async () => {
    const { codec, calls } = fakeCodec(800, 600);

    // Lourde malgré ses dimensions : réencodée, mais jamais agrandie.
    await compressImage(new Blob([new Uint8Array(2_000_000)], { type: 'image/jpeg' }), { codec });

    expect(calls).toEqual([{ width: 800, height: 600, quality: 0.8 }]);
    expect(fitWithin(1600, 900, 1600)).toEqual({ width: 1600, height: 900 });
  });

  it('une_image_deja_dans_les_limites_est_gardee_telle_quelle', async () => {
    const { codec, calls } = fakeCodec(1200, 760);
    const png = new Blob([new Uint8Array(76_590)], { type: 'image/png' });

    expect(await compressImage(png, { codec })).toBe(png);
    expect(calls).toEqual([]);
  });

  it('une_image_legere_d_un_format_non_accepte_est_reencodee', async () => {
    const { codec, calls } = fakeCodec(800, 600);

    const compressed = await compressImage(new Blob([new Uint8Array(5_000)], { type: 'image/webp' }), { codec });

    expect(calls).toEqual([{ width: 800, height: 600, quality: 0.8 }]);
    expect(compressed.type).toBe('image/jpeg');
  });
});
