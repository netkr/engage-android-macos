#pragma once
#include "guest.h"
#include "trainer_resources.h"
#include "trainer_sp.h"

/* Set once during installation of the verified main module's hooks, before
 * guest execution. Event IDs use the original desktop addresses. */
void engage_trainer_set_base(uint64_t main_base);
void engage_trainer_event(GuestCtx *guest, uint64_t desktop_pc);
