package com.astrovm.gripmaxxer.pitest;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

public class PresentationOnlyTest {
    private static final String SCREEN = "com/astrovm/gripmaxxer/ui/HistoryScreensKt";

    @Test
    public void onlyAnUnlabelledIconIsDecorative() {
        assertTrue(iconIsVisual(null));
        assertFalse(iconIsVisual("Delete workout"));
    }

    @Test
    public void aTimerVisualSetterDoesNotHideAnActionOrWindowUpdate() {
        String timer = "com/astrovm/gripmaxxer/feedback/FloatingTimer";
        MethodNode method = new MethodNode();
        method.name = "action";
        assertTrue(PresentationOnly.callIsVisual(timer, method, call("android/graphics/drawable/GradientDrawable", "setColor", "(I)V")));
        assertFalse(PresentationOnly.callIsVisual(timer, method, call("android/widget/ImageView", "setImageResource", "(I)V")));
        assertFalse(PresentationOnly.callIsVisual(timer, method, call("android/widget/ImageView", "setOnClickListener", "(Ljava/lang/Object;)V")));
        method.name = "relayout";
        assertFalse(PresentationOnly.callIsVisual(timer, method, call("android/view/WindowManager", "updateViewLayout", "(Ljava/lang/Object;)V")));
    }

    @Test
    public void measuringTheTimerIsPartOfDragBehavior() {
        String timer = "com/astrovm/gripmaxxer/feedback/FloatingTimer";
        String layout = "android/widget/LinearLayout";
        MethodNode method = new MethodNode();
        method.name = "<init>";
        assertFalse(PresentationOnly.callIsVisual(timer, method, call(layout, "setMinimumWidth", "(I)V")));
        assertFalse(PresentationOnly.callIsVisual(timer, method, call(layout, "setOrientation", "(I)V")));
        assertFalse(PresentationOnly.callIsVisual(timer, method, call(layout, "setPadding", "(IIII)V")));
        assertFalse(PresentationOnly.callIsVisual(timer, method, call("android/widget/TextView", "setTextSize", "(IF)V")));
        assertTrue(PresentationOnly.callIsVisual(timer, method, call("android/widget/TextView", "setTextColor", "(I)V")));
        method.name = "createFace";
        assertFalse(PresentationOnly.callIsVisual(timer, method, call(layout, "setOrientation", "(I)V")));
        method.name = "action";
        assertFalse(PresentationOnly.callIsVisual(timer, method, call("android/widget/ImageView", "setLayoutParams", "(Landroid/view/ViewGroup$LayoutParams;)V")));
        assertFalse(PresentationOnly.callIsVisual(timer, method, call("android/widget/LinearLayout$LayoutParams", "setMarginStart", "(I)V")));
        assertFalse(PresentationOnly.callIsVisual(timer, method, call("android/widget/LinearLayout$LayoutParams", "setMarginEnd", "(I)V")));
    }

    @Test
    public void aBlankLoadingBoxDoesNotHideAnAppScreen() {
        String app = "com/astrovm/gripmaxxer/ui/GripmaxxerAppKt";
        String boxOwner = "androidx/compose/foundation/layout/BoxKt";
        MethodNode screens = new MethodNode();
        screens.name = "Screens";
        assertTrue(PresentationOnly.callIsVisual(app, screens,
            call(boxOwner, "Box", "(Landroidx/compose/ui/Modifier;Landroidx/compose/runtime/Composer;I)V")));
        assertFalse(PresentationOnly.callIsVisual(app, screens, call(boxOwner, "Box",
            "(Landroidx/compose/ui/Modifier;Landroidx/compose/ui/Alignment;ZLkotlin/jvm/functions/Function3;Landroidx/compose/runtime/Composer;II)V")));
    }

    private static boolean iconIsVisual(String description) {
        MethodNode method = new MethodNode(Opcodes.ACC_STATIC, "History", "()V", null, null);
        method.visitInsn(Opcodes.ACONST_NULL); // ImageVector
        if (description == null) method.visitInsn(Opcodes.ACONST_NULL);
        else method.visitLdcInsn(description);
        MethodInsnNode icon = call("androidx/compose/material3/IconKt", "Icon-drawing", "(Ljava/lang/Object;Ljava/lang/String;)V");
        method.instructions.add(icon);
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(2, 0);
        return PresentationOnly.callIsVisual(SCREEN, method, icon);
    }

    private static MethodInsnNode call(String owner, String name, String descriptor) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, owner, name, descriptor);
    }
}
