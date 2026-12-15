#include "screen.h"

// Keep the same struct layouts as the client, then enable test assertions
// even when the client was compiled with NDEBUG.
#undef NDEBUG
#include <assert.h>

static void
on_ended(struct sc_controller *controller, bool error, void *userdata) {
    (void) controller;
    (void) error;
    (void) userdata;
    assert(false);
}

static void
scroll(struct sc_input_manager *im, float delta) {
    SDL_Event event = {
        .wheel = {
            .type = SDL_EVENT_MOUSE_WHEEL,
            .y = delta,
        },
    };
    sc_input_manager_handle_event(im, &event);
}

static void
expect_msg(struct sc_controller *controller, enum sc_control_msg_type type) {
    assert(!sc_vecdeque_is_empty(&controller->queue));
    struct sc_control_msg *msg = sc_vecdeque_popref(&controller->queue);
    assert(msg->type == type);
    assert(sc_vecdeque_is_empty(&controller->queue));
}

int
main(void) {
    const struct sc_controller_callbacks callbacks = {
        .on_ended = on_ended,
    };
    struct sc_controller controller;
    if (!sc_controller_init(&controller, SC_SOCKET_NONE, &callbacks, NULL)) {
        return 1;
    }

    struct sc_screen screen = {.video = true};
    struct sc_input_manager *im = &screen.im;
    struct sc_input_manager_params params = {
        .controller = &controller,
        .screen = &screen,
        .camera = true,
    };
    sc_input_manager_init(im, &params);

    scroll(im, 1);
    expect_msg(&controller, SC_CONTROL_MSG_TYPE_CAMERA_ZOOM_IN);
    scroll(im, -0.5f);
    assert(sc_vecdeque_is_empty(&controller.queue));
    scroll(im, -0.5f);
    expect_msg(&controller, SC_CONTROL_MSG_TYPE_CAMERA_ZOOM_OUT);
    scroll(im, 7);
    expect_msg(&controller, SC_CONTROL_MSG_TYPE_CAMERA_ZOOM_IN);
    scroll(im, 0);
    assert(sc_vecdeque_is_empty(&controller.queue));

    screen.paused = true;
    scroll(im, 1);
    screen.paused = false;
    screen.video = false;
    scroll(im, 1);
    screen.video = true;
    im->disconnected = true;
    scroll(im, 1);
    im->disconnected = false;
    im->controller = NULL;
    scroll(im, 1);
    assert(sc_vecdeque_is_empty(&controller.queue));

    sc_controller_destroy(&controller);
    return 0;
}
