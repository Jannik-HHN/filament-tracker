# 25 Familien für die DynamoDB-Konsole

[Zurück zur manuellen Einrichtung](../server-manuell.md#4-dynamodb) · [Datenquelle](../../infra/families.json)

In der Tabelle `filament-tracker` für jeden Block einzeln **Create item → JSON view → DynamoDB JSON** wählen. Den gesamten Editorinhalt durch genau einen Block ersetzen und speichern. Die Überschriften dienen zum Abhaken. Bei vorhandenen Schlüsseln zuerst den bisherigen Eintrag prüfen. Über **Edit item** lässt sich `enabled` später umstellen.

Für die erste Einzelmessung genügt der erste Eintrag. Nach dem Anlegen aller Einträge sind 17 Familien aktiv und 8 ausgeschaltet. Die Reihenfolge spielt für den Server keine Rolle.

## 1 · PLA Basic · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-basic-filament"
  },
  "name": {
    "S": "PLA Basic"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 2 · PLA Matte · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-matte"
  },
  "name": {
    "S": "PLA Matte"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 3 · PLA Palette · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-palette"
  },
  "name": {
    "S": "PLA Palette"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 4 · PLA Pure · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-pure"
  },
  "name": {
    "S": "PLA Pure"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 5 · PLA Basic Gradient · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-basic-gradient"
  },
  "name": {
    "S": "PLA Basic Gradient"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 6 · PLA Silk+ · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-silk-upgrade"
  },
  "name": {
    "S": "PLA Silk+"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 7 · PLA Silk Multi-Color · aus

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-silk-multi-color"
  },
  "name": {
    "S": "PLA Silk Multi-Color"
  },
  "enabled": {
    "BOOL": false
  }
}
```

## 8 · PLA Translucent · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-translucent"
  },
  "name": {
    "S": "PLA Translucent"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 9 · PLA Tough+ · aus

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-tough-upgrade"
  },
  "name": {
    "S": "PLA Tough+"
  },
  "enabled": {
    "BOOL": false
  }
}
```

## 10 · PLA Sparkle · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-sparkle"
  },
  "name": {
    "S": "PLA Sparkle"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 11 · PLA Metal · aus

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-metal"
  },
  "name": {
    "S": "PLA Metal"
  },
  "enabled": {
    "BOOL": false
  }
}
```

## 12 · PLA Marble · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-marble"
  },
  "name": {
    "S": "PLA Marble"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 13 · PLA Galaxy · aus

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-galaxy"
  },
  "name": {
    "S": "PLA Galaxy"
  },
  "enabled": {
    "BOOL": false
  }
}
```

## 14 · PLA Glow · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-glow"
  },
  "name": {
    "S": "PLA Glow"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 15 · PLA Wood · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-wood"
  },
  "name": {
    "S": "PLA Wood"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 16 · PLA Aero · aus

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-aero"
  },
  "name": {
    "S": "PLA Aero"
  },
  "enabled": {
    "BOOL": false
  }
}
```

## 17 · PLA-CF · aus

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "pla-cf"
  },
  "name": {
    "S": "PLA-CF"
  },
  "enabled": {
    "BOOL": false
  }
}
```

## 18 · PETG Basic · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "petg-basic"
  },
  "name": {
    "S": "PETG Basic"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 19 · PETG Matte · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "petg-matte"
  },
  "name": {
    "S": "PETG Matte"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 20 · PETG Translucent · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "petg-translucent"
  },
  "name": {
    "S": "PETG Translucent"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 21 · PETG-CF · aus

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "petg-cf"
  },
  "name": {
    "S": "PETG-CF"
  },
  "enabled": {
    "BOOL": false
  }
}
```

## 22 · TPU for AMS · aus

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "tpu-for-ams"
  },
  "name": {
    "S": "TPU for AMS"
  },
  "enabled": {
    "BOOL": false
  }
}
```

## 23 · TPU 95A HF · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "tpu-95a-hf"
  },
  "name": {
    "S": "TPU 95A HF"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 24 · TPU 85A / 90A · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "tpu-85a-tpu-90a"
  },
  "name": {
    "S": "TPU 85A / 90A"
  },
  "enabled": {
    "BOOL": true
  }
}
```

## 25 · TPU 75A (2,85 mm) · an

```json
{
  "pk": {
    "S": "FAMILY_CONFIG"
  },
  "sk": {
    "S": "tpu-75a-2-85mm"
  },
  "name": {
    "S": "TPU 75A (2,85 mm)"
  },
  "enabled": {
    "BOOL": true
  }
}
```

[Weiter mit den Protokollgruppen](../server-manuell.md#5-protokollgruppen)
