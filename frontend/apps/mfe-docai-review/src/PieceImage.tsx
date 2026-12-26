import type { DocumentPiece } from '@skyrocket/api-client';
import { useTranslation } from '@skyrocket/i18n/react';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useApi } from './api';

type Field = DocumentPiece['fields'][number];

/**
 * Image normalisée de la pièce, telle que l'IA l'a lue, avec un calque SVG des zones des champs à l'échelle : le calque
 * prend les dimensions réelles de l'image (viewBox), si bien que les zones suivent l'image quelle que soit sa taille
 * affichée. La zone du champ actif (survolé ou en saisie) est surlignée.
 */
export function PieceImage({
  quoteId,
  pieceId,
  label,
  fields,
  active,
}: {
  quoteId: string;
  pieceId: string;
  label: string;
  fields: readonly Field[];
  active: string | null;
}) {
  const { t } = useTranslation();
  const api = useApi();
  const image = useQuery({
    queryKey: ['piece-image', quoteId, pieceId],
    queryFn: () => api.getQuoteDocumentImage(quoteId, pieceId),
    staleTime: Infinity,
  });
  const [url, setUrl] = useState<string | null>(null);
  const [size, setSize] = useState<{ width: number; height: number } | null>(null);

  useEffect(() => {
    if (!image.data) {
      return undefined;
    }
    const objectUrl = URL.createObjectURL(image.data);
    setUrl(objectUrl);
    return () => URL.revokeObjectURL(objectUrl);
  }, [image.data]);

  if (image.isError) {
    return (
      <p role="alert" className="review-error">
        {t('review.imageFailed')}
      </p>
    );
  }
  if (!url) {
    return <p role="status">{t('review.imageLoading')}</p>;
  }
  const zones = fields.filter((field) => field.box);
  return (
    <figure className="review-figure">
      <img
        src={url}
        alt={t('review.imageAlt', { label })}
        onLoad={(event) => setSize({ width: event.currentTarget.naturalWidth, height: event.currentTarget.naturalHeight })}
      />
      {size && size.width > 0 && size.height > 0 ? (
        <svg className="review-zones" viewBox={`0 0 ${size.width} ${size.height}`} preserveAspectRatio="none" aria-hidden="true">
          {zones.map((field) => (
            <rect
              key={field.name}
              data-field={field.name}
              data-active={String(active === field.name)}
              x={field.box!.x}
              y={field.box!.y}
              width={field.box!.width}
              height={field.box!.height}
            />
          ))}
        </svg>
      ) : null}
    </figure>
  );
}
