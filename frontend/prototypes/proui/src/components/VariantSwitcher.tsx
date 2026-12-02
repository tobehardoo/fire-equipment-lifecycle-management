import { ArrowLeft, ArrowRight, Command } from "lucide-react";
import { variantMeta, type VariantKey } from "../data";

const order: VariantKey[] = ["workbench", "ledger", "spatial"];

interface VariantSwitcherProps {
  variant: VariantKey;
  onChange: (variant: VariantKey) => void;
}

export function VariantSwitcher({ variant, onChange }: VariantSwitcherProps) {
  if (!import.meta.env.DEV) return null;

  const index = order.indexOf(variant);
  const current = variantMeta[variant];
  const move = (direction: number) => {
    onChange(order[(index + direction + order.length) % order.length]);
  };

  return (
    <div className="prototype-switcher" role="navigation" aria-label="原型风格切换">
      <button type="button" onClick={() => move(-1)} aria-label="上一个原型">
        <ArrowLeft size={15} />
      </button>
      <div className="prototype-switcher-label">
        <span className="prototype-switcher-key">{current.key}</span>
        <span>
          <strong>{current.name}</strong>
          <small>{current.description}</small>
        </span>
      </div>
      <button type="button" onClick={() => move(1)} aria-label="下一个原型">
        <ArrowRight size={15} />
      </button>
      <span className="prototype-switcher-hint">
        <Command size={11} /> ← / →
      </span>
    </div>
  );
}
