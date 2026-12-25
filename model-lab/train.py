"""Train a 48x48 int8 rank classifier. Not loaded by the app."""

import random
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
CROPS = ROOT / "crops"
OUT = ROOT / "rank.tflite"
RANKS = (
    "ACE",
    "TWO",
    "THREE",
    "FOUR",
    "FIVE",
    "SIX",
    "SEVEN",
    "EIGHT",
    "NINE",
    "TEN",
    "JACK",
    "QUEEN",
    "KING",
)
EXT = {".png", ".jpg", ".jpeg", ".webp", ".bmp"}
# shortcut: 20 epochs from scratch on 48x48, raise it if a phone test still misses corners
EPOCHS = 20
MAX_BYTES = 1 << 20


def images_under(crops):
    if not crops.is_dir():
        return []
    return [
        p
        for p in crops.rglob("*")
        if p.is_file() and p.suffix.lower() in EXT
    ]


def class_index(folder):
    name = folder.upper()
    if name not in RANKS:
        return None
    return RANKS.index(name)


def labeled(images):
    pairs = []
    loose = []
    for path in images:
        rel = path.relative_to(CROPS)
        idx = class_index(rel.parts[0]) if len(rel.parts) > 1 else None
        if idx is None:
            loose.append(rel.as_posix())
        else:
            pairs.append((path, idx))
    return pairs, loose


def train(pairs):
    try:
        import tensorflow as tf
    except ImportError:
        sys.exit("tensorflow is not installed; not downloading weights")

    random.shuffle(pairs)
    xs = []
    ys = []
    for path, idx in pairs:
        raw = tf.io.read_file(str(path))
        img = tf.image.resize(tf.io.decode_image(raw, channels=3), (48, 48))
        img.set_shape((48, 48, 3))
        xs.append(img)
        ys.append(idx)
    x = tf.stack(xs)
    y = tf.constant(ys)

    model = tf.keras.Sequential(
        [
            tf.keras.layers.Input(shape=(48, 48, 3)),
            tf.keras.layers.Rescaling(1.0 / 255),
            tf.keras.layers.Conv2D(8, 3, strides=2, activation="relu"),
            tf.keras.layers.Conv2D(16, 3, strides=2, activation="relu"),
            tf.keras.layers.GlobalAveragePooling2D(),
            tf.keras.layers.Dense(len(RANKS), activation="softmax"),
        ]
    )
    model.compile(
        optimizer="adam",
        loss="sparse_categorical_crossentropy",
        metrics=["accuracy"],
    )
    model.fit(x, y, epochs=EPOCHS, batch_size=min(32, len(pairs)), shuffle=True)

    def representative():
        n = min(len(pairs), 100)
        for i in range(n):
            yield [tf.cast(x[i : i + 1], tf.float32)]

    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    converter.representative_dataset = representative
    converter.target_spec.supported_ops = [tf.lite.OpsSet.TFLITE_BUILTINS_INT8]
    converter.inference_input_type = tf.int8
    converter.inference_output_type = tf.int8
    blob = converter.convert()
    if len(blob) >= MAX_BYTES:
        sys.exit("model is %s bytes, over 1 MB; not written" % len(blob))
    OUT.write_bytes(blob)
    print("wrote %s (%s bytes)" % (OUT.name, len(blob)))


def self_check():
    assert len(RANKS) == 13
    assert [class_index(name) for name in RANKS] == list(range(13))
    assert class_index("A") is None
    assert class_index("ace") == 0
    assert images_under(ROOT / "no-such-crops") == []


def main():
    self_check()
    found = images_under(CROPS)
    if not found:
        print("model-lab/crops has no images; not training")
        return 0
    pairs, loose = labeled(found)
    if loose:
        sys.exit("unlabeled images, use crops/<RANK>/: " + ", ".join(loose))
    missing = [RANKS[i] for i in range(len(RANKS)) if all(idx != i for _, idx in pairs)]
    if missing:
        sys.exit("missing crops for: " + ", ".join(missing))
    train(pairs)
    return 0


if __name__ == "__main__":
    sys.exit(main())
