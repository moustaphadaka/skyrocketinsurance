"""Spécimens de pièces du parcours E2E (développement uniquement, jamais de vraies pièces).

Chaque carte est une image PNG de 1 200 × 760 qui porte, dans un bloc tEXt de mot-clé « skyrocket-specimen »,
les champs que l'adaptateur de spécimens du profil dev rend comme « lus » (ADR-0012), avec la zone en pixels où
chaque valeur est dessinée (console de revue, ADR-0040). L'image elle-même est illustrative : seul le bloc compte. Régénérer : python3 frontend/scripts/fixtures/specimens/generate.py
"""

import json
import random
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont
from PIL.PngImagePlugin import PngInfo

HERE = Path(__file__).resolve().parent
WIDTH, HEIGHT = 1200, 760


def field(value, confidence=0.97, drawn=None):
    """Champ « lu » ; drawn : texte réellement dessiné sur la carte, quand la lecture simulée s'en écarte."""
    entry = {"value": value, "confidence": confidence}
    if drawn is not None:
        entry["drawn"] = drawn
    return entry


SPECIMENS = {
    "identite-valide.png": (
        "CARTE NATIONALE D'IDENTITÉ — SPÉCIMEN",
        {
            "type": "IDENTITY",
            "fields": {
                "documentKind": field("CNI"),
                "surname": field("DIALLO"),
                "givenNames": field("MAMADOU"),
                "birthDate": field("1985-03-12"),
                "nationality": field("GIN"),
                "documentNumber": field("GN1234567"),
                "expiryDate": field("2034-06-30"),
            },
            "mrz": [],
        },
    ),
    "identite-expiree.png": (
        "CARTE NATIONALE D'IDENTITÉ — SPÉCIMEN",
        {
            "type": "IDENTITY",
            "fields": {
                "documentKind": field("CNI"),
                "surname": field("DIALLO"),
                "givenNames": field("MAMADOU"),
                "birthDate": field("1985-03-12"),
                "nationality": field("GIN"),
                "documentNumber": field("GN0987654"),
                "expiryDate": field("2024-05-31"),
            },
            "mrz": [],
        },
    ),
    "permis-b.png": (
        "PERMIS DE CONDUIRE — SPÉCIMEN",
        {
            "type": "DRIVING_LICENCE",
            "fields": {
                "surname": field("DIALLO"),
                "givenNames": field("MAMADOU"),
                "birthDate": field("1985-03-12"),
                "licenceNumber": field("GN-PC-2009-118"),
                "categories": field("A1 B"),
                "expiryDate": field("2033-01-15"),
            },
            "mrz": [],
        },
    ),
    "carte-grise-conjoint.png": (
        "CERTIFICAT D'IMMATRICULATION — SPÉCIMEN",
        {
            "type": "VEHICLE_REGISTRATION",
            "fields": {
                "plate": field("RC-4521-AB"),
                # Lecture fautive simulée (O lu à la place de 0) : la console de revue la fait corriger.
                "vin": field("VF1RFBOOX56123456", 0.71, drawn="VF1RFB00X56123456"),
                "fiscalPower": field("9"),
                "ownerName": field("AISSATOU BAH"),
                "make": field("RENAULT"),
                "model": field("CLIO"),
                "energy": field("ESSENCE"),
                "firstRegistrationDate": field("2019-04-02"),
            },
            "mrz": [],
        },
    ),
    # Carte grise conforme au devis du parcours e2e:arazzo : plaque, puissance et propriétaire déclarés.
    "carte-grise-valide.png": (
        "CERTIFICAT D'IMMATRICULATION — SPÉCIMEN",
        {
            "type": "VEHICLE_REGISTRATION",
            "fields": {
                "plate": field("RC-7310-GN"),
                "vin": field("VF1RFB00X56123456"),
                "fiscalPower": field("7"),
                "ownerName": field("MAMADOU DIALLO"),
                "make": field("RENAULT"),
                "model": field("CLIO"),
                "energy": field("ESSENCE"),
                "firstRegistrationDate": field("2019-04-02"),
            },
            "mrz": [],
        },
    ),
}


def card(title, content, seed):
    rng = random.Random(seed)
    image = Image.new("RGB", (WIDTH, HEIGHT), (236, 241, 234))
    draw = ImageDraw.Draw(image)
    for offset in range(-HEIGHT, WIDTH, 24):
        tone = 214 + rng.randint(0, 12)
        draw.line([(offset, HEIGHT), (offset + HEIGHT, 0)], fill=(tone, tone + 8, tone), width=2)
    font = ImageFont.load_default(size=34)
    small = ImageFont.load_default(size=28)
    draw.rectangle([18, 18, WIDTH - 18, HEIGHT - 18], outline=(30, 70, 50), width=6)
    draw.rectangle([40, 40, WIDTH - 40, 110], fill=(30, 70, 50))
    draw.text((60, 55), title, fill=(255, 255, 255), font=font)
    draw.rectangle([60, 150, 330, 480], outline=(30, 70, 50), width=4)
    draw.text((95, 300), "PHOTO", fill=(30, 70, 50), font=font)
    y = 150
    for name, value in content["fields"].items():
        label = f"{name} : "
        draw.text((380, y), label, fill=(20, 20, 20), font=small)
        x = 380 + round(draw.textlength(label, font=small))
        text = value.pop("drawn", value["value"])
        draw.text((x, y), text, fill=(20, 20, 20), font=small)
        left, top, right, bottom = draw.textbbox((x, y), text, font=small)
        value["box"] = [left, top, right - left, bottom - top]
        y += 52
    draw.text((60, HEIGHT - 90), "SPÉCIMEN SANS VALEUR — DONNÉES FICTIVES", fill=(160, 30, 30), font=small)
    return image


def main():
    for index, (name, (title, content)) in enumerate(SPECIMENS.items()):
        image = card(title, content, seed=index)
        info = PngInfo()
        info.add_text("skyrocket-specimen", json.dumps(content, ensure_ascii=True, separators=(",", ":")))
        image.save(HERE / name, pnginfo=info, optimize=True)
        print(name)


if __name__ == "__main__":
    main()
