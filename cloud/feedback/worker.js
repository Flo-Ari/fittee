// Apache-2.0
import module from './build/fittee_feedback_bg.wasm';
import { initSync, edge, ledger } from './build/fittee_feedback.js';

initSync({ module });

export default { fetch: edge };

export class FeedbackLedger {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
  }

  fetch(request) {
    return ledger(request, this.ctx.id.name, this.ctx.storage, this.env);
  }
}
